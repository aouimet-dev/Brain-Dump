package com.agenda.settings;

import com.agenda.config.AppMode;
import com.agenda.config.AppModeHolder;
import com.agenda.topic.Effort;
import com.agenda.topic.Note;
import com.agenda.topic.NoteRepository;
import com.agenda.topic.Priority;
import com.agenda.topic.Topic;
import com.agenda.topic.TopicRepository;
import com.agenda.topic.TopicState;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Mode PRODUCTION / TEST_SANDBOX et données de démonstration. Les opérations de masse ne sont
 * permises qu'en sandbox : elles ne peuvent jamais toucher la base réelle.
 */
@Service
public class SettingsService {

    private static final Logger log = LoggerFactory.getLogger(SettingsService.class);
    /** Table la plus récente du schéma : si elle manque, la sandbox est recréée. */
    private static final String LATEST_TABLE = "chat_messages";

    private final AppModeHolder modeHolder;
    private final JdbcTemplate jdbc;
    private final EntityManagerFactory emf;
    private final TopicRepository topics;
    private final NoteRepository notes;
    private final Clock clock;

    SettingsService(AppModeHolder modeHolder, JdbcTemplate jdbc, EntityManagerFactory emf,
                    TopicRepository topics, NoteRepository notes, Clock clock) {
        this.modeHolder = modeHolder;
        this.jdbc = jdbc;
        this.emf = emf;
        this.topics = topics;
        this.notes = notes;
        this.clock = clock;
    }

    public AppMode mode() {
        return modeHolder.get();
    }

    public synchronized AppMode switchTo(AppMode target) {
        var previous = modeHolder.get();
        if (target == previous) return previous;
        modeHolder.set(target);
        if (target == AppMode.TEST_SANDBOX) {
            try {
                ensureSandboxSchema();
                if (topics.count() == 0) insertDemoData();
            } catch (RuntimeException e) {
                modeHolder.set(previous);
                throw e;
            }
        }
        log.info("Mode : {} -> {}", previous, target);
        return target;
    }

    public synchronized void resetSandbox() {
        requireSandbox();
        clearAll();
    }

    public synchronized void seedDemoData() {
        requireSandbox();
        clearAll();
        insertDemoData();
    }

    private void requireSandbox() {
        if (modeHolder.get() != AppMode.TEST_SANDBOX) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Opération réservée au mode TEST_SANDBOX");
        }
    }

    /** Hibernate ne gère au démarrage que la base réelle : la sandbox est (re)créée ici si besoin. */
    private void ensureSandboxSchema() {
        var count = jdbc.queryForObject(
                "select count(*) from sqlite_master where type = 'table' and name = ?", Integer.class, LATEST_TABLE);
        if (count == null || count == 0) {
            var schema = emf.unwrap(SessionFactory.class).getSchemaManager();
            schema.dropMappedObjects(false);
            schema.exportMappedObjects(false);
            log.info("Schéma de la base sandbox (re)créé");
        }
    }

    private void clearAll() {
        jdbc.update("delete from chat_messages");
        jdbc.update("delete from signal_logs");
        jdbc.update("delete from topic_items");
    }

    private void insertDemoData() {
        var now = LocalDateTime.now(clock);
        var today = LocalDate.now(clock);

        var alpha = demo("DEMO-ALPHA", TopicState.ACTIONABLE, Effort.QUICK_WIN, Priority.NORMAL,
                "Réponse courte à envoyer.", "Envoyer la réponse");
        var beta = demo("DEMO-BETA", TopicState.ACTIONABLE, Effort.DEEP_WORK, Priority.HIGH,
                "Travail de fond à planifier.", "Rédiger le plan");
        beta.setDueOn(today.plusDays(2));
        var gamma = demo("DEMO-GAMMA", TopicState.WAITING_ON_OTHER, Effort.UNKNOWN, Priority.NORMAL,
                "En attente d'une réponse de l'équipe démo.", null);
        gamma.park(TopicState.WAITING_ON_OTHER, "Équipe démo", now.plusDays(3));
        var delta = demo("DEMO-DELTA", TopicState.SNOOZED, Effort.UNKNOWN, Priority.LOW, "Reporté à demain.", null);
        delta.park(TopicState.SNOOZED, null, now.plusDays(1));
        demo("DEMO-EPSILON", TopicState.DONE, Effort.QUICK_WIN, Priority.NORMAL, "Terminé.", null);

        for (var t : topics.saveAll(List.of(alpha, beta, gamma, delta))) {
            notes.save(new Note(t.getId(), t.getTitle() + " - " + t.getCurrentSummary()));
        }
    }

    private Topic demo(String title, TopicState state, Effort effort, Priority priority, String summary, String nextStep) {
        var t = new Topic(title);
        t.setState(state);
        t.setEffort(effort);
        t.setPriority(priority);
        t.setCurrentSummary(summary);
        t.setNextStep(nextStep);
        return topics.save(t);
    }
}
