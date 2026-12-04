package com.braindump.service;

import com.braindump.dto.Reflection;
import com.braindump.model.Recommendation;
import com.braindump.model.Task;
import com.braindump.repository.RecommendationRepository;
import com.braindump.repository.TaskRepository;
import com.braindump.service.LlmService.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Réflexion profonde, en arrière-plan : le modèle de réflexion relit toute la situation, condense les notes de chaque
 * tâche dans son résumé (la mémoire reste courte) et choisit la prochaine tâche. Le code ne décide pas : il calcule les
 * faits qu'un modèle calcule mal (retards, jours d'attente) et valide le choix.
 */
@Service
public class ReflectionService {

    private static final Logger log = LoggerFactory.getLogger(ReflectionService.class);
    private static final int NOTES_CHARS = 1_500;
    private static final int RECENTLY_DONE = 5;

    private final LlmService llm;
    private final TaskRepository tasks;
    private final RecommendationRepository recommendations;
    private final TransactionTemplate tx;
    private final Clock clock;

    ReflectionService(LlmService llm, TaskRepository tasks, RecommendationRepository recommendations,
                      PlatformTransactionManager txManager, Clock clock) {
        this.llm = llm;
        this.tasks = tasks;
        this.recommendations = recommendations;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    private record Snapshot(List<Task> open, List<Task> done) { }

    /** @throws LlmService.Unavailable ou {@link LlmService.InvalidOutput} : rien n'est modifié */
    public Recommendation reflect() {
        var now = LocalDateTime.now(clock);
        var snapshot = tx.execute(_ -> {
            tasks.wakeDue(now);
            return new Snapshot(TaskService.relevant(tasks.findByStatusNot(Task.Status.DONE), TriageService.MAX_TASKS),
                    tasks.findByStatusOrderByCompletedAtDesc(Task.Status.DONE, Limit.of(RECENTLY_DONE)));
        });
        var system = LlmService.prompt("reflection", Map.of(
                "now", LlmService.now(now),
                "calendar", LlmService.calendar(now.toLocalDate()),
                "tasks", describe(snapshot.open(), now),
                "done", snapshot.done().isEmpty() ? "(rien)" : snapshot.done().stream()
                        .map(t -> "- " + t.getTitle() + " (" + t.getCompletedAt().toLocalDate() + ")").collect(Collectors.joining("\n"))));
        var result = llm.call(Role.REFLECTION, system, "Décide de ma prochaine tâche.", Reflection.SCHEMA, Reflection.class);
        var model = llm.model(Role.REFLECTION).orElse(null);
        return tx.execute(_ -> apply(result, snapshot.open(), model, now));
    }

    Recommendation apply(Reflection result, List<Task> seen, String model, LocalDateTime now) {
        // Seules les tâches qui avaient des notes à condenser reçoivent un résumé (sinon le modèle en invente un).
        var seenAt = seen.stream().filter(t -> t.getNotes() != null)
                .collect(Collectors.toMap(Task::getId, t -> Objects.requireNonNullElse(t.getUpdatedAt(), now)));
        var condensed = 0;
        for (var summary : result.summaries()) {
            if (summary.summary() == null || summary.summary().isBlank()) continue;
            var task = tasks.findById(summary.taskId()).orElse(null);
            // Une tâche modifiée par un triage pendant la réflexion garde ses notes : la prochaine réflexion les verra.
            if (task == null || !task.isOpen() || !seenAt.containsKey(task.getId())
                    || !Objects.equals(seenAt.get(task.getId()), task.getUpdatedAt())) continue;
            task.condense(summary.summary());
            condensed++;
        }
        var todo = tasks.findByStatusNot(Task.Status.DONE).stream().filter(t -> t.getStatus() == Task.Status.TODO).toList();
        var next = todo.stream().filter(t -> t.getId().equals(result.nextTaskId())).findFirst();
        String why = result.why();
        if (next.isEmpty() && !todo.isEmpty()) {
            next = todo.stream().min(Comparator.comparing(Task::getDueOn, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(Task::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder())));
            why = "Choisie par défaut (échéance la plus proche, sinon la plus ancienne) : le modèle n'a pas désigné une tâche à faire valide.";
        }
        if (todo.isEmpty()) why = "Rien à faire pour l'instant : tout ce qui est ouvert attend quelqu'un ou quelque chose.";
        log.info("Réflexion ({}) : prochaine tâche {}, {} résumé(s) condensé(s)", model, next.map(Task::getId).orElse(null), condensed);
        return recommendations.save(new Recommendation(next.map(Task::getId).orElse(null), why, result.analysis(), result.insights(), model, now));
    }

    /** Tâches avec les faits calculés, leur résumé et leurs notes non encore condensées. */
    static String describe(List<Task> open, LocalDateTime now) {
        if (open.isEmpty()) return "(aucune)";
        var today = now.toLocalDate();
        return open.stream().map(t -> {
            var facts = new ArrayList<String>();
            facts.add(t.getStatus() == Task.Status.WAITING ? "en attente" : "à faire");
            if (t.getDueOn() != null) {
                long days = ChronoUnit.DAYS.between(today, t.getDueOn());
                facts.add(days < 0 ? "EN RETARD de " + -days + " j (échéance " + t.getDueOn() + ")"
                        : days == 0 ? "échéance AUJOURD'HUI" : "échéance " + t.getDueOn() + " (dans " + days + " j)");
            }
            if (t.getStatus() == Task.Status.WAITING) {
                facts.add((t.getWaitingOn() != null ? "attend " + t.getWaitingOn() : "reportée")
                        + (t.getWakeUpAt() != null ? ", retour prévu " + t.getWakeUpAt().toLocalDate() : ""));
            } else if (t.getWaitingOn() != null) {
                facts.add("de retour d'attente de " + t.getWaitingOn());
            }
            if (t.isQuick()) facts.add("rapide (moins de 15 min)");
            if (t.getCreatedAt() != null) facts.add("créée il y a " + ChronoUnit.DAYS.between(t.getCreatedAt().toLocalDate(), today) + " j");
            if (t.getUpdatedAt() != null) {
                long idle = ChronoUnit.DAYS.between(t.getUpdatedAt().toLocalDate(), today);
                if (idle >= 7) facts.add("pas touchée depuis " + idle + " j");
            }
            var block = new StringBuilder("#").append(t.getId()).append(" · ").append(t.getTitle()).append(" · ")
                    .append(t.getCategory() == null ? "sans catégorie" : t.getCategory()).append(" · ").append(String.join(" · ", facts));
            if (t.getSummary() != null) block.append("\n   Résumé : ").append(t.getSummary());
            if (t.getNotes() != null) {
                block.append("\n   Notes :\n").append(TriageService.truncate(t.getNotes(), NOTES_CHARS).lines()
                        .map(line -> "   - " + line.replaceFirst("^\\[[0-9-]+] ", "")).collect(Collectors.joining("\n")));
            }
            return block.toString();
        }).collect(Collectors.joining("\n"));
    }
}
