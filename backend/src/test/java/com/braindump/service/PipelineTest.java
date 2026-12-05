package com.braindump.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.braindump.Await;
import com.braindump.dto.Reflection;
import com.braindump.dto.Triage;
import com.braindump.dto.Triage.Action;
import com.braindump.dto.Triage.Change;
import com.braindump.model.Dump;
import com.braindump.model.Task;
import com.braindump.repository.DumpRepository;
import com.braindump.repository.RecommendationRepository;
import com.braindump.repository.TaskRepository;
import com.braindump.service.LlmService.Role;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Le pipeline complet avec le modèle simulé : file, lots, réflexion différée, garde-fous, pannes. */
@SpringBootTest
class PipelineTest {

    @MockitoSpyBean
    LlmService llm;

    @Autowired
    DumpService dumps;

    @Autowired
    TriageService triage;

    @Autowired
    ReflectionService reflection;

    @Autowired
    DumpRepository dumpRepository;

    @Autowired
    TaskRepository tasks;

    @Autowired
    RecommendationRepository recommendations;

    private final List<String> triagePrompts = new CopyOnWriteArrayList<>();

    /** Pipeline à l'arrêt (rien de planifié d'un test précédent), puis tables vidées sur le worker. */
    @BeforeEach
    void clean() {
        reset(llm);
        triagePrompts.clear();
        Await.exclusive(dumps, () -> {
            recommendations.deleteAll();
            dumpRepository.deleteAll();
            tasks.deleteAll();
        });
    }

    private static Change create(int source, String title, String category) {
        return new Change(source, Action.CREATE, null, title, category, null, null, null, null, null, null);
    }

    private void triageReturns(Change... changes) {
        doAnswer(call -> {
                    triagePrompts.add(call.getArgument(2));
                    return new Triage(List.of(changes));
                })
                .when(llm)
                .call(eq(Role.TRIAGE), anyString(), anyString(), anyString(), eq(Triage.class));
    }

    private void reflectionReturns(Reflection result) {
        doReturn(result)
                .when(llm)
                .call(eq(Role.REFLECTION), anyString(), anyString(), anyString(), eq(Reflection.class));
    }

    @Test
    void aDumpAddedDuringTriageGoesToTheNextBatchThenOneReflectionFollows() throws Exception {
        var release = new CountDownLatch(1);
        doAnswer(call -> {
                    triagePrompts.add(call.getArgument(2));
                    if (triagePrompts.size() == 1) {
                        release.await(5, TimeUnit.SECONDS);
                    }
                    return new Triage(List.of(create(1, "Tâche " + triagePrompts.size(), "Travail")));
                })
                .when(llm)
                .call(eq(Role.TRIAGE), anyString(), anyString(), anyString(), eq(Triage.class));
        reflectionReturns(new Reflection("ok", List.of(), null, "La plus urgente.", List.of()));

        var first = dumps.submit("premier");
        Await.until(() -> triagePrompts.size() == 1);
        assertThat(dumpRepository.findById(first.getId()).orElseThrow().getStatus())
                .isEqualTo(Dump.Status.PROCESSING);

        dumps.submit("deuxième");
        dumps.submit("troisième");
        release.countDown();

        Await.until(() -> recommendations.count() == 1);
        assertThat(triagePrompts).hasSize(2);
        assertThat(triagePrompts.get(0)).contains("premier").doesNotContain("deuxième");
        assertThat(triagePrompts.get(1)).contains("DUMP 1 :\ndeuxième", "DUMP 2 :\ntroisième");
        assertThat(dumpRepository.findAll()).allMatch(d -> d.getStatus() == Dump.Status.DONE);

        Thread.sleep(500);
        assertThat(recommendations.count())
                .as("une seule réflexion pour le lot")
                .isEqualTo(1);
    }

    @Test
    void triageGuardsWhatTheModelSays() {
        var today = LocalDate.now();
        var twoDaysAgo = LocalDateTime.now().minusDays(2);
        var existing = tasks.save(new Task("Finaliser l'estimé", "Admin", twoDaysAgo));
        existing.waitFor("Paul", LocalDateTime.now().plusDays(3), twoDaysAgo);
        tasks.save(existing);

        triageReturns(
                new Change(
                        1,
                        Action.CREATE,
                        null,
                        "Renouveler le passeport",
                        "admin.",
                        "Expire bientôt",
                        null,
                        true,
                        today.minusDays(1),
                        null,
                        null),
                new Change(
                        1,
                        Action.UPDATE,
                        existing.getId(),
                        null,
                        null,
                        "Paul a envoyé les chiffres",
                        Triage.State.TODO,
                        null,
                        null,
                        null,
                        null),
                new Change(2, Action.CREATE, null, "Relancer Marie", "Travail", null, null, null, null, "Marie", null),
                new Change(
                        2,
                        Action.UPDATE,
                        9999L,
                        "Tâche inconnue devenue nouvelle",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null),
                new Change(2, Action.COMPLETE, 9999L, null, null, null, null, null, null, null, null),
                new Change(2, Action.CREATE, null, "  ", null, null, null, null, null, null, null));
        var a = dumpRepository.save(new Dump("un", LocalDateTime.now()));
        var b = dumpRepository.save(new Dump("deux", LocalDateTime.now()));

        triage.triage(List.of(a.getId(), b.getId()));

        var byTitle = tasks.findAll().stream().collect(Collectors.toMap(Task::getTitle, t -> t));
        assertThat(byTitle)
                .containsOnlyKeys(
                        "Finaliser l'estimé",
                        "Renouveler le passeport",
                        "Relancer Marie",
                        "Tâche inconnue devenue nouvelle");

        var passport = byTitle.get("Renouveler le passeport");
        assertThat(passport.getCategory()).as("catégorie existante reprise").isEqualTo("Admin");
        assertThat(passport.getDueOn()).as("date passée ignorée").isNull();
        assertThat(passport.isQuick()).isTrue();
        assertThat(passport.getNotes()).endsWith("Expire bientôt");

        var estimate = byTitle.get("Finaliser l'estimé");
        assertThat(estimate.getStatus()).as("blocage levé").isEqualTo(Task.Status.TODO);
        assertThat(estimate.getWaitingOn()).isNull();

        var marie = byTitle.get("Relancer Marie");
        assertThat(marie.getStatus()).isEqualTo(Task.Status.WAITING);
        assertThat(marie.getWakeUpAt())
                .as("attente sans date : demain 9 h")
                .isEqualTo(today.plusDays(1).atTime(9, 0));

        assertThat(dumpRepository.findById(a.getId()).orElseThrow().getChanges())
                .containsExactly(
                        "Ajoutée : Renouveler le passeport (Admin, rapide)",
                        "Mise à jour : Finaliser l'estimé (Admin)");
        assertThat(dumpRepository.findById(b.getId()).orElseThrow().getChanges())
                .hasSize(2);
    }

    @Test
    void reflectionCondensesNotesAndFallsBackWhenTheChoiceIsInvalid() {
        var now = LocalDateTime.now();
        var later = tasks.save(new Task("Plus tard", "Maison", now));

        var soon = new Task("Bientôt", "Travail", now);
        soon.setDueOn(LocalDate.now().plusDays(2));
        soon.addNote("Le client veut la version 2", now);
        soon = tasks.save(soon);

        var waiting = new Task("Attente", "Travail", now);
        waiting.waitFor("Paul", now.plusDays(2), now);
        waiting = tasks.save(waiting);

        reflectionReturns(new Reflection(
                "analyse",
                List.of(new Reflection.Summary(soon.getId(), "Le client veut la v2.")),
                waiting.getId(),
                "Parce que.",
                List.of("Une observation")));
        var touchedAt = tasks.findById(soon.getId()).orElseThrow().getUpdatedAt();

        var recommendation = reflection.reflect();

        assertThat(recommendation.getTaskId())
                .as("une tâche en attente n'est jamais recommandée")
                .isEqualTo(soon.getId());
        assertThat(recommendation.getWhy()).startsWith("Choisie par défaut");
        assertThat(recommendation.getInsights()).containsExactly("Une observation");

        var condensed = tasks.findById(soon.getId()).orElseThrow();
        assertThat(condensed.getSummary()).isEqualTo("Le client veut la v2.");
        assertThat(condensed.getNotes()).isNull();
        assertThat(condensed.getUpdatedAt())
                .as("condenser n'est pas une activité")
                .isEqualTo(touchedAt);
        assertThat(later.getId()).isNotNull();
    }

    @Test
    void reflectionNeverOverwritesATaskTouchedSinceItWasRead() {
        var now = LocalDateTime.now();
        var task = new Task("Tâche", "Travail", now.minusHours(1));
        task.addNote("ancienne note", now.minusHours(1));
        task = tasks.save(task);
        var seen = List.of(tasks.findById(task.getId()).orElseThrow());

        var touched = tasks.findById(task.getId()).orElseThrow();
        touched.addNote("note arrivée pendant la réflexion", now);
        tasks.save(touched);

        var summary = new Reflection.Summary(task.getId(), "résumé");
        reflection.apply(new Reflection("a", List.of(summary), task.getId(), "ok", List.of()), seen, "test", now);

        var after = tasks.findById(task.getId()).orElseThrow();
        assertThat(after.getSummary()).isNull();
        assertThat(after.getNotes()).contains("ancienne note", "note arrivée pendant la réflexion");
    }

    @Test
    void ollamaDownKeepsDumpsQueuedAndRetries() {
        doThrow(new LlmService.Unavailable("Ollama : connexion refusée", null))
                .when(llm)
                .call(eq(Role.TRIAGE), anyString(), anyString(), anyString(), any());

        var dump = dumps.submit("appeler le garage");
        Await.until(() -> dumps.nextRetryAt() != null);
        assertThat(dumpRepository.findById(dump.getId()).orElseThrow().getStatus())
                .isEqualTo(Dump.Status.PENDING);
        assertThat(dumps.lastError()).contains("connexion refusée");

        triageReturns(create(1, "Appeler le garage", "Auto"));
        reflectionReturns(new Reflection("a", List.of(), null, "ok", List.of()));
        Await.until(() -> dumpRepository.findById(dump.getId()).orElseThrow().getStatus() == Dump.Status.DONE);
        Await.until(() -> dumps.lastError() == null && dumps.nextRetryAt() == null);
    }

    @Test
    void unreadableOutputTwiceMarksTheDumpFailedUntilRetried() {
        doThrow(new LlmService.InvalidOutput("réponse illisible", null))
                .when(llm)
                .call(eq(Role.TRIAGE), anyString(), anyString(), anyString(), any());

        var dump = dumps.submit("???");
        Await.until(() -> dumpRepository.findById(dump.getId()).orElseThrow().getStatus() == Dump.Status.FAILED);

        triageReturns(create(1, "Comprise", "Travail"));
        reflectionReturns(new Reflection("a", List.of(), null, "ok", List.of()));

        dumps.retry(dump.getId());
        Await.until(() -> dumpRepository.findById(dump.getId()).orElseThrow().getStatus() == Dump.Status.DONE);
    }
}
