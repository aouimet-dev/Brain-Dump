package com.braindump.service;

import com.braindump.dto.Triage;
import com.braindump.dto.Triage.Change;
import com.braindump.model.Dump;
import com.braindump.model.Task;
import com.braindump.repository.DumpRepository;
import com.braindump.repository.TaskRepository;
import com.braindump.service.LlmService.Role;
import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Triage rapide d'un lot de dumps : un appel au modèle de triage, puis application des changements avec garde-fous. Le
 * modèle ne voit que les tâches ouvertes (résumés courts) et les dumps du lot, jamais l'historique.
 */
@Service
public class TriageService {

    private static final Logger log = LoggerFactory.getLogger(TriageService.class);
    static final int MAX_TASKS = 60;
    private static final int SUMMARY_CHARS = 200;
    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.CANADA_FRENCH);

    private final LlmService llm;
    private final TaskRepository tasks;
    private final DumpRepository dumps;
    private final TransactionTemplate tx;
    private final Clock clock;

    TriageService(
            LlmService llm,
            TaskRepository tasks,
            DumpRepository dumps,
            PlatformTransactionManager txManager,
            Clock clock) {
        this.llm = llm;
        this.tasks = tasks;
        this.dumps = dumps;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    private record Context(List<Dump> batch, List<Task> open, List<String> categories) {}

    /**
     * Trie le lot (ids figés au départ). {@link LlmService.Unavailable} : le lot repasse en file.
     * {@link LlmService.InvalidOutput} : tentative comptée (deuxième échec = {@code FAILED}), puis relancée.
     */
    public void triage(List<Long> ids) {
        var now = LocalDateTime.now(clock);
        var context = tx.execute(_ -> {
            tasks.wakeDue(now);
            var batch = dumps.findAllById(ids);
            batch.forEach(Dump::processing);
            var saved = dumps.saveAll(batch);
            return new Context(saved, tasks.findByStatusNot(Task.Status.DONE), tasks.categories());
        });

        var system = systemPrompt(context, now);
        var user = numbered(context.batch());

        Triage result;
        try {
            result = llm.call(Role.TRIAGE, system, user, Triage.SCHEMA, Triage.class);
        } catch (LlmService.Unavailable e) {
            requeue(ids);
            throw e;
        } catch (LlmService.InvalidOutput e) {
            markInvalid(ids, e.getMessage(), now);
            throw e;
        }

        try {
            tx.executeWithoutResult(_ -> apply(result, ids, now));
        } catch (RuntimeException e) {
            // Sortie du modèle impossible à appliquer : comptée comme une réponse illisible (jamais bloqué en
            // PROCESSING).
            log.error("Changements inapplicables", e);
            markInvalid(ids, e.getMessage(), now);
            throw new LlmService.InvalidOutput("changements inapplicables : " + e.getMessage(), e);
        }

        log.info(
                "Triage de {} dump(s) : {} changement(s)",
                ids.size(),
                result.changes().size());
    }

    private static String systemPrompt(Context context, LocalDateTime now) {
        var categories = context.categories().isEmpty() ? "(aucune)" : String.join(", ", context.categories());
        var openTasks = describe(TaskService.relevant(context.open(), MAX_TASKS));

        Map<String, Object> values = Map.ofEntries(
                Map.entry("now", LlmService.now(now)),
                Map.entry("calendar", LlmService.calendar(now.toLocalDate())),
                Map.entry("categories", categories),
                Map.entry("tasks", openTasks));
        return LlmService.prompt("triage", values);
    }

    /** Les dumps du lot, numérotés : « DUMP 1 : … », « DUMP 2 : … ». */
    private static String numbered(List<Dump> batch) {
        return IntStream.range(0, batch.size())
                .mapToObj(i -> "DUMP " + (i + 1) + " :\n" + batch.get(i).getContent())
                .collect(Collectors.joining("\n\n"));
    }

    /** Ollama indisponible : le lot repasse en file, sans compter de tentative. */
    private void requeue(List<Long> ids) {
        tx.executeWithoutResult(_ -> {
            var batch = dumps.findAllById(ids);
            batch.forEach(Dump::pending);
            dumps.saveAll(batch);
        });
    }

    /** Réponse illisible : une tentative est comptée sur chaque dump du lot. */
    private void markInvalid(List<Long> ids, String message, LocalDateTime now) {
        tx.executeWithoutResult(_ -> {
            var batch = dumps.findAllById(ids);
            batch.forEach(dump -> dump.invalid(message, now));
            dumps.saveAll(batch);
        });
    }

    /** Applique les changements et note, sur chaque dump, ce qui a été fait (lisible). */
    void apply(Triage triage, List<Long> ids, LocalDateTime now) {
        var batch = dumps.findAllById(ids);
        var open = tasks.findByStatusNot(Task.Status.DONE).stream()
                .collect(Collectors.toMap(Task::getId, Function.identity()));
        var categories = new ArrayList<>(tasks.categories());
        var applied = batch.stream().map(_ -> new ArrayList<String>()).toList();

        for (var change : triage.changes()) {
            var line = switch (change.action()) {
                case CREATE -> create(change, categories, now);
                case UPDATE -> updateOrCreate(change, open, categories, now);
                case COMPLETE -> complete(change, open, now);
            };

            var source = change.source() == null ? 1 : Math.clamp(change.source(), 1, batch.size());
            if (line != null) {
                applied.get(source - 1).add(line);
            } else {
                log.warn("Changement ignoré (tâche inconnue ou sans titre) : {}", change);
            }
        }

        for (int i = 0; i < batch.size(); i++) {
            batch.get(i).done(applied.get(i), now);
        }
    }

    private String create(Change change, List<String> categories, LocalDateTime now) {
        if (isBlank(change.title())) {
            return null;
        }

        var task = new Task(change.title().strip(), category(change.category(), categories), now);
        fill(task, change, now);
        tasks.save(task);
        return "Ajoutée : " + task.getTitle() + details(task);
    }

    /**
     * UPDATE appliqué seulement si la note parle bien de la tâche visée. Tâche inconnue ou mauvais rattachement :
     * nouvelle tâche si le titre proposé est différent ; sinon l'info est signalée dans le fil du dump plutôt que
     * collée à la mauvaise tâche.
     */
    private String updateOrCreate(Change change, Map<Long, Task> open, List<String> categories, LocalDateTime now) {
        var task = change.taskId() == null ? null : open.get(change.taskId());
        if (task == null) {
            return create(change, categories, now);
        }

        if (related(task, change)) {
            return update(task, change, categories, now);
        }

        log.warn("UPDATE refusé : la note ne parle pas de « {} » : {}", task.getTitle(), change.note());
        if (!key(task.getTitle()).equals(key(String.valueOf(change.title())))) {
            return create(change, categories, now);
        }
        return "À revoir (non classé) : " + change.note();
    }

    private String update(Task task, Change change, List<String> categories, LocalDateTime now) {
        if (!isBlank(change.title())) {
            task.setTitle(change.title().strip());
        }
        if (!isBlank(change.category())) {
            task.setCategory(category(change.category(), categories));
        }

        fill(task, change, now);
        return "Mise à jour : " + task.getTitle() + details(task);
    }

    private static String complete(Change change, Map<Long, Task> open, LocalDateTime now) {
        var task = change.taskId() == null ? null : open.remove(change.taskId());
        if (task == null) {
            return null;
        }

        task.complete(now);
        return "Terminée : " + task.getTitle();
    }

    /** Champs communs, validés : dates passées ignorées, attente sans date de retour = demain 9 h. */
    private void fill(Task task, Change change, LocalDateTime now) {
        var today = now.toLocalDate();
        if (change.dueDate() != null && !change.dueDate().isBefore(today)) {
            task.setDueOn(change.dueDate());
        }
        if (change.quick() != null) {
            task.setQuick(change.quick());
        }

        var who = isBlank(change.waitingOn()) ? null : change.waitingOn().strip();
        if (change.status() == Triage.State.TODO) {
            task.todo(now);
        } else if (change.status() == Triage.State.WAITING || who != null) {
            // Une simple date de retour sans attente ni report explicite n'immobilise pas la tâche (petit modèle trop
            // zélé).
            var wakeUpDate = change.wakeUpDate();
            var wake = wakeUpDate != null && wakeUpDate.isAfter(today) ? wakeUpDate : today.plusDays(1);
            task.waitFor(who, wake.atTime(9, 0), now);
        }

        if (!isBlank(change.note())) {
            task.addNote(change.note(), now);
        }
        task.touch(now);
    }

    private static final Set<String> STOP = Set.of(
            "pour", "avec", "dans", "mais", "faut", "fait", "faire", "c'est", "cette", "tache", "sont", "elle", "leur",
            "plus", "tout", "aussi", "avant", "apres", "encore", "enfin", "merci");

    /**
     * Garde-fou contre le mauvais rattachement (un petit modèle colle volontiers une info à la mauvaise tâche) : la
     * note du changement doit partager au moins un mot significatif avec la tâche (titre, résumé, notes, attente). Sans
     * note, rien à vérifier.
     */
    static boolean related(Task task, Change change) {
        if (isBlank(change.note())) {
            return true;
        }

        var taskText = String.join(
                " ",
                task.getTitle(),
                Objects.toString(task.getSummary(), ""),
                Objects.toString(task.getNotes(), ""),
                Objects.toString(task.getWaitingOn(), ""));
        var known = stems(taskText);
        return stems(change.note()).stream().anyMatch(known::contains);
    }

    /** Mots de 4 lettres et plus, sans accents ni mots vides, réduits à 5 lettres (« envoyé » ≈ « envoyer »). */
    private static Set<String> stems(String text) {
        return Arrays.stream(key(text).split("[^\\p{L}\\p{N}']+"))
                .map(w -> w.replaceFirst("^[a-z]'", ""))
                .filter(w -> w.length() >= 4 && !STOP.contains(w))
                .map(w -> w.length() > 5 ? w.substring(0, 5) : w)
                .collect(Collectors.toSet());
    }

    /** Reprend la forme d'une catégorie existante équivalente (« admin. » → « Admin ») ; sinon la crée. */
    static String category(String name, List<String> existing) {
        if (isBlank(name)) {
            return null;
        }

        var cleaned = name.strip().replaceAll("[\\p{Punct}\\s]+$", "");
        if (cleaned.isEmpty()) {
            return null;
        }

        var key = key(cleaned);
        for (var known : existing) {
            if (key(known).equals(key)) {
                return known;
            }
        }

        var created = Character.toUpperCase(cleaned.charAt(0)) + cleaned.substring(1);
        existing.add(created);
        return created;
    }

    private static String key(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .strip();
    }

    private static boolean isBlank(String text) {
        return text == null || text.isBlank();
    }

    private static String details(Task task) {
        var parts = new ArrayList<String>();
        if (task.getCategory() != null) {
            parts.add(task.getCategory());
        }
        if (task.getDueOn() != null) {
            parts.add("échéance " + SHORT.format(task.getDueOn()));
        }
        if (task.getStatus() == Task.Status.WAITING) {
            var who = task.getWaitingOn() != null ? "attend " + task.getWaitingOn() : "reportée";
            parts.add(who + " jusqu'au " + SHORT.format(task.getWakeUpAt()));
        }
        if (task.isQuick()) {
            parts.add("rapide");
        }

        return parts.isEmpty() ? "" : " (" + String.join(", ", parts) + ")";
    }

    /** Une ligne par tâche ouverte : ce dont le triage a besoin pour reconnaître une tâche existante. */
    static String describe(List<Task> open) {
        if (open.isEmpty()) {
            return "(aucune)";
        }

        return open.stream().map(TriageService::line).collect(Collectors.joining("\n"));
    }

    /** « #12 · Titre · Catégorie · à faire » suivi, au besoin, de l'attente, de l'échéance et du résumé. */
    private static String line(Task task) {
        var waiting = task.getStatus() == Task.Status.WAITING;
        var line = new StringBuilder("#")
                .append(task.getId())
                .append(" · ")
                .append(task.getTitle())
                .append(" · ")
                .append(task.getCategory() == null ? "sans catégorie" : task.getCategory())
                .append(" · ")
                .append(waiting ? "en attente" : "à faire");

        if (waiting && task.getWaitingOn() != null) {
            line.append(" · attend ").append(task.getWaitingOn());
        }
        if (task.getDueOn() != null) {
            line.append(" · échéance ").append(task.getDueOn());
        }
        if (task.getSummary() != null) {
            line.append(" · ").append(truncate(task.getSummary(), SUMMARY_CHARS));
        }

        return line.toString();
    }

    static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
