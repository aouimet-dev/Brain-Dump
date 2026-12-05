package com.braindump.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.braindump.Await;
import com.braindump.dto.Triage.Action;
import com.braindump.dto.Triage.Change;
import com.braindump.model.Task;
import com.braindump.repository.TaskRepository;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Import unique de l'ancienne application (Agenda Copilot) et normalisation des catégories. */
@SpringBootTest
class TaskServiceTest {

    @Autowired
    TaskService service;

    @Autowired
    TaskRepository tasks;

    @Autowired
    DumpService dumps;

    @BeforeEach
    void clean() {
        Await.exclusive(dumps, tasks::deleteAll);
    }

    /** Un UPDATE de la tâche n° 1 qui ne porte qu'une note. */
    private static Change noteOnTask1(String note) {
        return new Change(1, Action.UPDATE, 1L, null, null, note, null, null, null, null, null);
    }

    @Test
    void importsOpenProjectsFromTheOldAppWithoutModifyingIt(@TempDir Path dir) throws Exception {
        var legacy = dir.resolve("agenda.db");
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + legacy);
                var sql = connection.createStatement()) {
            sql.execute("""
                    create table topic_items (id integer primary key, title varchar not null, aliases text, current_summary text,
                      next_step text, state varchar not null, waiting_on varchar, wake_up_at timestamp, due_on date,
                      priority varchar, estimated_effort varchar, created_at timestamp, updated_at timestamp)""");
            sql.execute("insert into topic_items (title, current_summary, next_step, state, estimated_effort) "
                    + "values ('ABR', 'Migration en cours.', 'Valider le schéma', 'ACTIONABLE', 'QUICK_WIN')");
            sql.execute("insert into topic_items (title, state, waiting_on) values ('BIG', 'WAITING_ON_OTHER', 'CSI')");
            sql.execute("insert into topic_items (title, state) values ('Fini', 'DONE')");
        }
        var before = Files.getLastModifiedTime(legacy);

        assertThat(service.importLegacy(legacy)).isEqualTo(2);

        var imported = tasks.findAll();
        assertThat(imported).extracting(Task::getTitle).containsExactlyInAnyOrder("ABR", "BIG");

        var abr = imported.stream()
                .filter(t -> t.getTitle().equals("ABR"))
                .findFirst()
                .orElseThrow();
        assertThat(abr.getStatus()).isEqualTo(Task.Status.TODO);
        assertThat(abr.isQuick()).isTrue();
        assertThat(abr.getSummary()).isEqualTo("Migration en cours. Prochaine étape : Valider le schéma");

        var big = imported.stream()
                .filter(t -> t.getTitle().equals("BIG"))
                .findFirst()
                .orElseThrow();
        assertThat(big.getStatus()).isEqualTo(Task.Status.WAITING);
        assertThat(big.getWaitingOn()).isEqualTo("CSI");

        assertThat(Files.getLastModifiedTime(legacy))
                .as("ancienne base jamais modifiée")
                .isEqualTo(before);
    }

    @Test
    void anUpdateMustTalkAboutTheTaskItTargets() {
        var now = LocalDateTime.now();
        var passport = new Task("Renouveler le passeport", "Admin", now);
        var estimate = new Task("Finaliser l'estimé Desjardins", "Travail", now);
        estimate.waitFor("Paul", now.plusDays(1), now);

        var note = noteOnTask1("Paul a envoyé les chiffres pour Desjardins");
        assertThat(TriageService.related(estimate, note)).isTrue();
        assertThat(TriageService.related(passport, note)).isFalse();

        var plural = noteOnTask1("Les passeports expirent bientôt");
        assertThat(TriageService.related(passport, plural)).isTrue();
    }

    @Test
    void categoriesReuseAnExistingEquivalentForm() {
        var existing = new ArrayList<>(List.of("Admin", "Santé"));

        assertThat(TriageService.category("admin.", existing)).isEqualTo("Admin");
        assertThat(TriageService.category(" sante ", existing)).isEqualTo("Santé");
        assertThat(TriageService.category("maison", existing)).isEqualTo("Maison");
        assertThat(TriageService.category("MAISON", existing)).isEqualTo("Maison");
        assertThat(TriageService.category("  ", existing)).isNull();
    }
}
