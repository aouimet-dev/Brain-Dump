package com.braindump.service;

import com.braindump.config.AppPaths;
import com.braindump.dto.Dashboard;
import com.braindump.dto.Dashboard.AgendaEntry;
import com.braindump.model.Recommendation;
import com.braindump.model.Task;
import com.braindump.repository.RecommendationRepository;
import com.braindump.repository.TaskRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Actions manuelles (boutons), tableau de bord et import unique de l'ancienne application. */
@Service
public class TaskService {

    private static final Logger log = LoggerFactory.getLogger(TaskService.class);
    private static final int AGENDA_DAYS = 14;

    /** Échéance la plus proche d'abord, puis la plus ancienne. */
    static final Comparator<Task> BY_DUE = Comparator.comparing(
                    Task::getDueOn, Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(Task::getCreatedAt, Comparator.nullsLast(Comparator.naturalOrder()));

    /** Ancien projet d'Agenda Copilot → tâche ; les projets terminés ne sont pas repris. */
    private static final String LEGACY_IMPORT = """
            INSERT INTO tasks (title, status, quick, summary, due_on, waiting_on, wake_up_at, created_at, updated_at)
            SELECT title,
                   CASE WHEN state = 'ACTIONABLE' THEN 'TODO' ELSE 'WAITING' END,
                   CASE WHEN estimated_effort = 'QUICK_WIN' THEN 1 ELSE 0 END,
                   nullif(trim(coalesce(current_summary, '') || CASE WHEN next_step IS NULL THEN ''
                        ELSE ' Prochaine étape : ' || next_step END), ''),
                   due_on, waiting_on, wake_up_at, created_at, updated_at
            FROM legacy.topic_items WHERE state <> 'DONE'
            """;

    public record Patch(String title, String category, LocalDate dueOn, Boolean quick) {}

    private final TaskRepository tasks;
    private final RecommendationRepository recommendations;
    private final DumpService dumps;
    private final LlmService llm;
    private final SettingsService settings;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    TaskService(
            TaskRepository tasks,
            RecommendationRepository recommendations,
            DumpService dumps,
            LlmService llm,
            SettingsService settings,
            JdbcTemplate jdbc,
            Clock clock) {
        this.tasks = tasks;
        this.recommendations = recommendations;
        this.dumps = dumps;
        this.llm = llm;
        this.settings = settings;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public Dashboard dashboard() {
        var now = LocalDateTime.now(clock);
        tasks.wakeDue(now);
        var open = tasks.findByStatusNot(Task.Status.DONE);

        var recommendation = recommendations.findFirstByOrderByIdDesc();
        var next = recommendation.flatMap(r -> next(r, open)).orElse(null);
        var nextId = next == null ? null : next.task().getId();

        var todo = open.stream()
                .filter(t -> t.getStatus() == Task.Status.TODO && !t.getId().equals(nextId))
                .sorted(BY_DUE)
                .toList();
        var waiting = open.stream()
                .filter(t -> t.getStatus() == Task.Status.WAITING)
                .sorted(Comparator.comparing(Task::getWakeUpAt, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        return new Dashboard(
                next,
                recommendation.map(Recommendation::getInsights).orElse(List.of()),
                todo.stream().filter(Task::isQuick).toList(),
                todo.stream().filter(t -> !t.isQuick()).toList(),
                waiting,
                tasks.findByStatusOrderByCompletedAtDesc(Task.Status.DONE, Limit.of(20)),
                agenda(open, now.toLocalDate()),
                categories(open),
                status());
    }

    /** La tâche recommandée par la dernière réflexion, si elle est encore à faire. */
    private static Optional<Dashboard.Next> next(Recommendation recommendation, List<Task> open) {
        return open.stream()
                .filter(t -> t.getStatus() == Task.Status.TODO && t.getId().equals(recommendation.getTaskId()))
                .findFirst()
                .map(t -> new Dashboard.Next(
                        t,
                        recommendation.getWhy(),
                        recommendation.getAnalysis(),
                        recommendation.getModel(),
                        recommendation.getCreatedAt()));
    }

    /** Nombre de tâches ouvertes par catégorie, la plus chargée d'abord. */
    private static List<Dashboard.Category> categories(List<Task> open) {
        var counts = open.stream()
                .collect(Collectors.groupingBy(
                        t -> Objects.requireNonNullElse(t.getCategory(), "Sans catégorie"), Collectors.counting()));
        Comparator<Dashboard.Category> busiestFirst =
                Comparator.comparingLong(Dashboard.Category::open).reversed().thenComparing(Dashboard.Category::name);

        return counts.entrySet().stream()
                .map(e -> new Dashboard.Category(e.getKey(), e.getValue()))
                .sorted(busiestFirst)
                .toList();
    }

    private Dashboard.Status status() {
        var models = llm.models();
        return new Dashboard.Status(
                models.available(),
                models.triage(),
                models.reflection(),
                models.missing(),
                models.installed(),
                dumps.pending(),
                dumps.processing(),
                dumps.reflecting(),
                dumps.reflectionAt(),
                dumps.nextRetryAt(),
                dumps.lastError(),
                settings.mode().name(),
                settings.testCopiedAt());
    }

    static List<AgendaEntry> agenda(List<Task> open, LocalDate today) {
        var horizon = today.plusDays(AGENDA_DAYS);

        return open.stream()
                .<AgendaEntry>mapMulti((t, out) -> {
                    var due = t.getDueOn();
                    if (due != null && due.isBefore(horizon)) {
                        out.accept(new AgendaEntry(due, AgendaEntry.Kind.DUE, t.getId(), t.getTitle()));
                    }

                    var wakeUp =
                            t.getWakeUpAt() == null ? null : t.getWakeUpAt().toLocalDate();
                    if (t.getStatus() == Task.Status.WAITING && wakeUp != null && wakeUp.isBefore(horizon)) {
                        out.accept(new AgendaEntry(wakeUp, AgendaEntry.Kind.WAKE_UP, t.getId(), t.getTitle()));
                    }
                })
                .sorted(Comparator.comparing(AgendaEntry::date).thenComparing(AgendaEntry::kind))
                .toList();
    }

    /**
     * Les {@code max} tâches les plus pertinentes à montrer au modèle : échéance la plus proche, puis les plus
     * récentes.
     */
    static List<Task> relevant(Collection<Task> open, int max) {
        Comparator<Task> byDueThenRecent = Comparator.comparing(
                        Task::getDueOn, Comparator.nullsLast(Comparator.<LocalDate>naturalOrder()))
                .thenComparing(Task::getUpdatedAt, Comparator.nullsLast(Comparator.reverseOrder()));

        return open.stream().sorted(byDueThenRecent).limit(max).toList();
    }

    @Transactional
    public Task complete(long id) {
        var task = find(id);
        task.complete(LocalDateTime.now(clock));
        dumps.reflectSoon();
        return task;
    }

    @Transactional
    public Task snooze(long id, int days) {
        var task = find(id);
        var now = LocalDateTime.now(clock);
        var until = now.toLocalDate().plusDays(Math.clamp(days, 1, 365)).atTime(9, 0);
        task.waitFor(null, until, now);
        dumps.reflectSoon();
        return task;
    }

    @Transactional
    public Task reopen(long id) {
        var task = find(id);
        task.todo(LocalDateTime.now(clock));
        dumps.reflectSoon();
        return task;
    }

    @Transactional
    public Task update(long id, Patch patch) {
        var task = find(id);
        if (patch.title() != null && !patch.title().isBlank()) {
            task.setTitle(patch.title().strip());
        }
        if (patch.category() != null) {
            task.setCategory(
                    patch.category().isBlank() ? null : patch.category().strip());
        }
        if (patch.dueOn() != null) {
            task.setDueOn(patch.dueOn());
        }
        if (patch.quick() != null) {
            task.setQuick(patch.quick());
        }

        task.touch(LocalDateTime.now(clock));
        return task;
    }

    @Transactional
    public void delete(long id) {
        tasks.delete(find(id));
        dumps.reflectSoon();
    }

    private Task find(long id) {
        return tasks.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Tâche introuvable"));
    }

    /**
     * Premier démarrage de Brain Dump : on reprend les projets ouverts d'Agenda Copilot (ancienne base jamais
     * modifiée).
     */
    @EventListener(ApplicationReadyEvent.class)
    @Order(0)
    void importOnFirstStart(ApplicationReadyEvent event) {
        var env = event.getApplicationContext().getEnvironment();
        var legacy = Path.of(env.getProperty("braindump.legacy-db", ""));
        if (Boolean.getBoolean(AppPaths.FRESH_PROPERTY) && Files.isRegularFile(legacy)) {
            log.info("{} projet(s) importé(s) depuis {}", importLegacy(legacy), legacy);
        }
    }

    /**
     * Copie les projets ouverts de l'ancienne table {@code topic_items} ; la base d'origine est ouverte en lecture
     * seule.
     */
    int importLegacy(Path legacyDb) {
        var path = legacyDb.toAbsolutePath().toString().replace('\\', '/').replace("'", "''");
        var uri = "file:" + path + "?mode=ro";

        Integer imported = jdbc.execute((ConnectionCallback<Integer>) connection -> {
            try (var statement = connection.createStatement()) {
                statement.execute("ATTACH DATABASE '" + uri + "' AS legacy");
                try {
                    return statement.executeUpdate(LEGACY_IMPORT);
                } finally {
                    statement.execute("DETACH DATABASE legacy");
                }
            } catch (SQLException e) {
                log.warn("Import de l'ancienne base impossible : {}", e.getMessage());
                return 0;
            }
        });
        return Objects.requireNonNull(imported);
    }
}
