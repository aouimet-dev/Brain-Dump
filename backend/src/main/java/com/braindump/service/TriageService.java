package com.braindump.service;

import com.braindump.dto.Triage;
import com.braindump.dto.Triage.Change;
import com.braindump.model.Dump;
import com.braindump.model.Task;
import com.braindump.repository.DumpRepository;
import com.braindump.repository.TaskRepository;
import com.braindump.service.LlmService.Role;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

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

/**
 * Triage rapide d'un lot de dumps : un appel au modèle de triage, puis application des changements avec garde-fous.
 * Le modèle ne voit que les tâches ouvertes (résumés courts) et les dumps du lot, jamais l'historique.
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

    TriageService(LlmService llm, TaskRepository tasks, DumpRepository dumps, PlatformTransactionManager txManager, Clock clock) {
        this.llm = llm;
        this.tasks = tasks;
        this.dumps = dumps;
        this.tx = new TransactionTemplate(txManager);
        this.clock = clock;
    }

    private record Context(List<Dump> batch, List<Task> open, List<String> categories) { }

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
            return new Context(dumps.saveAll(batch), tasks.findByStatusNot(Task.Status.DONE), tasks.categories());
        });
        var system = LlmService.prompt("triage", Map.of(
                "now", LlmService.now(now),
                "calendar", LlmService.calendar(now.toLocalDate()),
                "categories", context.categories().isEmpty() ? "(aucune)" : String.join(", ", context.categories()),
                "tasks", describe(TaskService.relevant(context.open(), MAX_TASKS))));
        var user = IntStream.range(0, context.batch().size())
                .mapToObj(i -> "DUMP " + (i + 1) + " :\n" + context.batch().get(i).getContent())
                .collect(Collectors.joining("\n\n"));
        Triage result;
        try {
            result = llm.call(Role.TRIAGE, system, user, Triage.SCHEMA, Triage.class);
        } catch (LlmService.Unavailable e) {
            tx.executeWithoutResult(_ -> dumps.saveAll(dumps.findAllById(ids).stream().peek(Dump::pending).toList()));
            throw e;
        } catch (LlmService.InvalidOutput e) {
            tx.executeWithoutResult(_ -> dumps.saveAll(dumps.findAllById(ids).stream().peek(d -> d.invalid(e.getMessage(), now)).toList()));
            throw e;
        }
        try {
            tx.executeWithoutResult(_ -> apply(result, ids, now));
        } catch (RuntimeException e) {
            // Sortie du modèle impossible à appliquer : compté comme une réponse illisible (jamais bloqué en PROCESSING).
            log.error("Changements inapplicables", e);
            tx.executeWithoutResult(_ -> dumps.saveAll(dumps.findAllById(ids).stream().peek(d -> d.invalid(e.getMessage(), now)).toList()));
            throw new LlmService.InvalidOutput("changements inapplicables : " + e.getMessage(), e);
        }
        log.info("Triage de {} dump(s) : {} changement(s)", ids.size(), result.changes().size());
    }

    /** Applique les changements et note, sur chaque dump, ce qui a été fait (lisible). */
    void apply(Triage triage, List<Long> ids, LocalDateTime now) {
        var batch = dumps.findAllById(ids);
        var open = tasks.findByStatusNot(Task.Status.DONE).stream().collect(Collectors.toMap(Task::getId, Function.identity()));
        var categories = new ArrayList<>(tasks.categories());
        var applied = batch.stream().map(_ -> new ArrayList<String>()).toList();
        for (var change : triage.changes()) {
            var line = switch (change.action()) {
                case CREATE -> create(change, categories, now);
                case UPDATE -> {
                    var task = change.taskId() == null ? null : open.get(change.taskId());
                    if (task != null && related(task, change)) yield update(task, change, categories, now);
                    if (task != null) log.warn("UPDATE refusé : la note ne parle pas de « {} » : {}", task.getTitle(), change.note());
                    // Tâche inconnue ou mauvais rattachement : nouvelle tâche si le titre proposé est différent ;
                    // sinon l'info est signalée dans le fil du dump plutôt que collée à la mauvaise tâche.
                    if (task == null || !key(task.getTitle()).equals(key(String.valueOf(change.title())))) yield create(change, categories, now);
                    yield "À revoir (non classé) : " + change.note();
                }
                case COMPLETE -> {
                    var task = change.taskId() == null ? null : open.remove(change.taskId());
                    if (task == null) yield null;
                    task.complete(now);
                    yield "Terminée : " + task.getTitle();
                }
            };
            var source = change.source() == null ? 1 : Math.clamp(change.source(), 1, batch.size());
            if (line != null) applied.get(source - 1).add(line);
            else log.warn("Changement ignoré (tâche inconnue ou sans titre) : {}", change);
        }
        for (int i = 0; i < batch.size(); i++) batch.get(i).done(applied.get(i), now);
    }

    private String create(Change change, List<String> categories, LocalDateTime now) {
        if (change.title() == null || change.title().isBlank()) return null;
        var task = new Task(change.title().strip(), category(change.category(), categories), now);
        fill(task, change, now);
        tasks.save(task);
        return "Ajoutée : " + task.getTitle() + details(task);
    }

    private String update(Task task, Change change, List<String> categories, LocalDateTime now) {
        if (change.title() != null && !change.title().isBlank()) task.setTitle(change.title().strip());
        if (change.category() != null && !change.category().isBlank()) task.setCategory(category(change.category(), categories));
        fill(task, change, now);
        return "Mise à jour : " + task.getTitle() + details(task);
    }

    /** Champs communs, validés : dates passées ignorées, attente sans date de retour = demain 9 h. */
    private void fill(Task task, Change change, LocalDateTime now) {
        var today = now.toLocalDate();
        if (change.dueDate() != null && !change.dueDate().isBefore(today)) task.setDueOn(change.dueDate());
        if (change.quick() != null) task.setQuick(change.quick());
        var who = change.waitingOn() == null || change.waitingOn().isBlank() ? null : change.waitingOn().strip();
        if (change.status() == Triage.State.TODO) {
            task.todo(now);
        } else if (change.status() == Triage.State.WAITING || who != null) {
            // Une simple date de retour sans attente ni report explicite n'immobilise pas la tâche (petit modèle trop zélé).
            var wake = change.wakeUpDate() != null && change.wakeUpDate().isAfter(today) ? change.wakeUpDate() : today.plusDays(1);
            task.waitFor(who, wake.atTime(9, 0), now);
        }
        if (change.note() != null && !change.note().isBlank()) task.addNote(change.note(), now);
        task.touch(now);
    }

    private static final Set<String> STOP = Set.of("pour", "avec", "dans", "mais", "faut", "fait", "faire", "c'est", "cette",
            "tache", "sont", "elle", "leur", "plus", "tout", "aussi", "avant", "apres", "encore", "enfin", "merci");

    /**
     * Garde-fou contre le mauvais rattachement (un petit modèle colle volontiers une info à la mauvaise tâche) :
     * la note du changement doit partager au moins un mot significatif avec la tâche (titre, résumé, notes, attente).
     * Sans note, rien à vérifier.
     */
    static boolean related(Task task, Change change) {
        if (change.note() == null || change.note().isBlank()) return true;
        var known = stems(String.join(" ", task.getTitle(), Objects.toString(task.getSummary(), ""),
                Objects.toString(task.getNotes(), ""), Objects.toString(task.getWaitingOn(), "")));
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
        if (name == null || name.isBlank()) return null;
        var cleaned = name.strip().replaceAll("[\\p{Punct}\\s]+$", "");
        if (cleaned.isEmpty()) return null;
        var key = key(cleaned);
        for (var known : existing) if (key(known).equals(key)) return known;
        var created = Character.toUpperCase(cleaned.charAt(0)) + cleaned.substring(1);
        existing.add(created);
        return created;
    }

    private static String key(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).strip();
    }

    private static String details(Task task) {
        var parts = new ArrayList<String>();
        if (task.getCategory() != null) parts.add(task.getCategory());
        if (task.getDueOn() != null) parts.add("échéance " + SHORT.format(task.getDueOn()));
        if (task.getStatus() == Task.Status.WAITING) {
            parts.add((task.getWaitingOn() != null ? "attend " + task.getWaitingOn() : "reportée")
                    + " jusqu'au " + SHORT.format(task.getWakeUpAt()));
        }
        if (task.isQuick()) parts.add("rapide");
        return parts.isEmpty() ? "" : " (" + String.join(", ", parts) + ")";
    }

    /** Une ligne par tâche ouverte : ce dont le triage a besoin pour reconnaître une tâche existante. */
    static String describe(List<Task> open) {
        if (open.isEmpty()) return "(aucune)";
        return open.stream().map(t -> {
            var line = new StringBuilder("#").append(t.getId()).append(" · ").append(t.getTitle())
                    .append(" · ").append(t.getCategory() == null ? "sans catégorie" : t.getCategory())
                    .append(" · ").append(t.getStatus() == Task.Status.WAITING ? "en attente" : "à faire");
            if (t.getWaitingOn() != null && t.getStatus() == Task.Status.WAITING) line.append(" · attend ").append(t.getWaitingOn());
            if (t.getDueOn() != null) line.append(" · échéance ").append(t.getDueOn());
            if (t.getSummary() != null) line.append(" · ").append(truncate(t.getSummary(), SUMMARY_CHARS));
            return line.toString();
        }).collect(Collectors.joining("\n"));
    }

    static String truncate(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }
}
