package com.braindump.service;

import com.braindump.dto.Reflection;
import com.braindump.model.Recommendation;
import com.braindump.model.Task;
import com.braindump.repository.RecommendationRepository;
import com.braindump.repository.TaskRepository;
import com.braindump.service.LlmService.Role;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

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

    ReflectionService(
            LlmService llm,
            TaskRepository tasks,
            RecommendationRepository recommendations,
            PlatformTransactionManager txManager,
            Clock clock) {
        this.llm = llm;
        this.tasks = tasks;
        this.recommendations = recommendations;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    private record Snapshot(List<Task> open, List<Task> done) {}

    /** @throws LlmService.Unavailable ou {@link LlmService.InvalidOutput} : rien n'est modifié */
    public Recommendation reflect() {
        var now = LocalDateTime.now(clock);
        var snapshot = tx.execute(_ -> {
            tasks.wakeDue(now);
            var open = TaskService.relevant(tasks.findByStatusNot(Task.Status.DONE), TriageService.MAX_TASKS);
            var done = tasks.findByStatusOrderByCompletedAtDesc(Task.Status.DONE, Limit.of(RECENTLY_DONE));
            return new Snapshot(open, done);
        });

        var system = LlmService.prompt(
                "reflection",
                Map.of(
                        "now", LlmService.now(now),
                        "calendar", LlmService.calendar(now.toLocalDate()),
                        "tasks", describe(snapshot.open(), now),
                        "done", recentlyDone(snapshot.done())));
        var result =
                llm.call(Role.REFLECTION, system, "Décide de ma prochaine tâche.", Reflection.SCHEMA, Reflection.class);
        var model = llm.model(Role.REFLECTION).orElse(null);

        return tx.execute(_ -> apply(result, snapshot.open(), model, now));
    }

    private static String recentlyDone(List<Task> done) {
        if (done.isEmpty()) {
            return "(rien)";
        }

        return done.stream()
                .map(t -> "- " + t.getTitle() + " (" + t.getCompletedAt().toLocalDate() + ")")
                .collect(Collectors.joining("\n"));
    }

    Recommendation apply(Reflection result, List<Task> seen, String model, LocalDateTime now) {
        var condensed = condense(result.summaries(), seen, now);

        var todo = tasks.findByStatusNot(Task.Status.DONE).stream()
                .filter(t -> t.getStatus() == Task.Status.TODO)
                .toList();
        var next =
                todo.stream().filter(t -> t.getId().equals(result.nextTaskId())).findFirst();
        var why = result.why();

        if (next.isEmpty() && !todo.isEmpty()) {
            next = todo.stream().min(TaskService.BY_DUE);
            why = "Choisie par défaut (échéance la plus proche, sinon la plus ancienne) : "
                    + "le modèle n'a pas désigné une tâche à faire valide.";
        }
        if (todo.isEmpty()) {
            why = "Rien à faire pour l'instant : tout ce qui est ouvert attend quelqu'un ou quelque chose.";
        }

        var nextId = next.map(Task::getId).orElse(null);
        log.info("Réflexion ({}) : prochaine tâche {}, {} résumé(s) condensé(s)", model, nextId, condensed);
        return recommendations.save(new Recommendation(nextId, why, result.analysis(), result.insights(), model, now));
    }

    /** Remplace les notes des tâches par le résumé du modèle ; renvoie le nombre de tâches condensées. */
    private int condense(List<Reflection.Summary> summaries, List<Task> seen, LocalDateTime now) {
        // Seules les tâches qui avaient des notes à condenser reçoivent un résumé (sinon le modèle en invente un).
        var seenAt = seen.stream()
                .filter(t -> t.getNotes() != null)
                .collect(Collectors.toMap(Task::getId, t -> Objects.requireNonNullElse(t.getUpdatedAt(), now)));

        var condensed = 0;
        for (var summary : summaries) {
            if (summary.summary() == null || summary.summary().isBlank()) {
                continue;
            }

            var task = tasks.findById(summary.taskId()).orElse(null);
            // Une tâche modifiée par un triage pendant la réflexion garde ses notes : la prochaine réflexion les verra.
            if (task == null
                    || !task.isOpen()
                    || !seenAt.containsKey(task.getId())
                    || !Objects.equals(seenAt.get(task.getId()), task.getUpdatedAt())) {
                continue;
            }

            task.condense(summary.summary());
            condensed++;
        }
        return condensed;
    }

    /** Tâches avec les faits calculés, leur résumé et leurs notes non encore condensées. */
    static String describe(List<Task> open, LocalDateTime now) {
        if (open.isEmpty()) {
            return "(aucune)";
        }

        var today = now.toLocalDate();
        return open.stream().map(task -> block(task, today)).collect(Collectors.joining("\n"));
    }

    /** « #12 · Titre · Catégorie · faits… », puis le résumé et les notes sur les lignes suivantes. */
    private static String block(Task task, LocalDate today) {
        var block = new StringBuilder("#")
                .append(task.getId())
                .append(" · ")
                .append(task.getTitle())
                .append(" · ")
                .append(task.getCategory() == null ? "sans catégorie" : task.getCategory())
                .append(" · ")
                .append(String.join(" · ", facts(task, today)));

        if (task.getSummary() != null) {
            block.append("\n   Résumé : ").append(task.getSummary());
        }

        if (task.getNotes() != null) {
            var notes = TriageService.truncate(task.getNotes(), NOTES_CHARS)
                    .lines()
                    .map(line -> "   - " + line.replaceFirst("^\\[[0-9-]+] ", ""))
                    .collect(Collectors.joining("\n"));
            block.append("\n   Notes :\n").append(notes);
        }

        return block.toString();
    }

    /** Les faits qu'un modèle calcule mal : retards, jours d'attente, ancienneté. */
    private static List<String> facts(Task task, LocalDate today) {
        var waiting = task.getStatus() == Task.Status.WAITING;
        var facts = new ArrayList<String>();
        facts.add(waiting ? "en attente" : "à faire");

        if (task.getDueOn() != null) {
            facts.add(due(task.getDueOn(), today));
        }

        if (waiting) {
            var who = task.getWaitingOn() != null ? "attend " + task.getWaitingOn() : "reportée";
            var back = task.getWakeUpAt() != null
                    ? ", retour prévu " + task.getWakeUpAt().toLocalDate()
                    : "";
            facts.add(who + back);
        } else if (task.getWaitingOn() != null) {
            facts.add("de retour d'attente de " + task.getWaitingOn());
        }

        if (task.isQuick()) {
            facts.add("rapide (moins de 15 min)");
        }

        if (task.getCreatedAt() != null) {
            long age = ChronoUnit.DAYS.between(task.getCreatedAt().toLocalDate(), today);
            facts.add("créée il y a " + age + " j");
        }

        if (task.getUpdatedAt() != null) {
            long idle = ChronoUnit.DAYS.between(task.getUpdatedAt().toLocalDate(), today);
            if (idle >= 7) {
                facts.add("pas touchée depuis " + idle + " j");
            }
        }

        return facts;
    }

    private static String due(LocalDate dueOn, LocalDate today) {
        long days = ChronoUnit.DAYS.between(today, dueOn);
        if (days < 0) {
            return "EN RETARD de " + -days + " j (échéance " + dueOn + ")";
        }
        if (days == 0) {
            return "échéance AUJOURD'HUI";
        }
        return "échéance " + dueOn + " (dans " + days + " j)";
    }
}
