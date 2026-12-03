package com.agenda.service;

import com.agenda.config.AppModeHolder;
import com.agenda.model.AdvisoryState;
import com.agenda.model.AppMode;
import com.agenda.model.EffortEstimate;
import com.agenda.model.SignalLog;
import com.agenda.model.TopicItem;
import com.agenda.model.TopicState;
import com.agenda.repository.AdvisoryStateRepository;
import com.agenda.repository.SignalLogRepository;
import com.agenda.repository.TopicItemRepository;
import jakarta.persistence.EntityManagerFactory;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.hibernate.SessionFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.time.LocalDateTime;

/**
 * Gère le mode PRODUCTION / TEST_SANDBOX (routage de base de données) ainsi que le cycle de vie
 * des données de démonstration. Les opérations de masse (reset / seed) ne sont autorisées qu'en
 * sandbox : elles ne peuvent jamais toucher la base réelle.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SettingsService {

    private final AppModeHolder modeHolder;
    private final DataSource dataSource;
    private final EntityManagerFactory entityManagerFactory;
    private final TopicItemRepository topicItemRepository;
    private final SignalLogRepository signalLogRepository;
    private final AdvisoryStateRepository advisoryStateRepository;

    public AppMode getMode() {
        return modeHolder.get();
    }

    public synchronized AppMode setMode(AppMode newMode) {
        AppMode previous = modeHolder.get();
        if (newMode == previous) {
            return previous;
        }
        modeHolder.set(newMode);
        if (newMode == AppMode.TEST_SANDBOX) {
            try {
                ensureSandboxSchema();
                if (topicItemRepository.count() == 0) {
                    insertDemoData();
                }
            } catch (RuntimeException e) {
                modeHolder.set(previous);
                throw e;
            }
        }
        log.info("Mode applicatif: {} -> {}", previous, newMode);
        return newMode;
    }

    public synchronized void resetSandbox() {
        requireSandbox();
        clearAll();
        log.info("Base sandbox réinitialisée (vide)");
    }

    public synchronized void seedDemoData() {
        requireSandbox();
        clearAll();
        insertDemoData();
        log.info("Données de démonstration insérées dans la base sandbox");
    }

    private void requireSandbox() {
        if (modeHolder.get() != AppMode.TEST_SANDBOX) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Opération réservée au mode TEST_SANDBOX");
        }
    }

    /** Crée les tables dans la base sandbox si elle est vierge (Hibernate ne l'a pas initialisée au démarrage). */
    private void ensureSandboxSchema() {
        Integer tables = new JdbcTemplate(dataSource).queryForObject(
                "select count(*) from sqlite_master where type = 'table' and name = 'topic_items'", Integer.class);
        if (tables == null || tables == 0) {
            entityManagerFactory.unwrap(SessionFactory.class).getSchemaManager().exportMappedObjects(false);
            log.info("Schéma de la base sandbox créé");
        }
    }

    private void clearAll() {
        advisoryStateRepository.deleteAllInBatch();
        signalLogRepository.deleteAllInBatch();
        topicItemRepository.deleteAllInBatch();
    }

    private void insertDemoData() {
        LocalDateTime now = LocalDateTime.now();

        TopicItem alpha = topicItemRepository.save(TopicItem.builder()
                .title("DEMO-ALPHA")
                .state(TopicState.ACTIONABLE)
                .estimatedEffort(EffortEstimate.QUICK_WIN)
                .currentSummary("Réponse courte à envoyer. Sujet de démonstration.")
                .build());
        TopicItem beta = topicItemRepository.save(TopicItem.builder()
                .title("DEMO-BETA")
                .state(TopicState.ACTIONABLE)
                .estimatedEffort(EffortEstimate.DEEP_WORK)
                .currentSummary("Travail de fond à planifier. Sujet de démonstration.")
                .build());
        TopicItem gamma = topicItemRepository.save(TopicItem.builder()
                .title("DEMO-GAMMA")
                .state(TopicState.WAITING_ON_OTHER)
                .waitingOn("Équipe démo")
                .wakeUpAt(now.plusDays(3))
                .estimatedEffort(EffortEstimate.UNKNOWN)
                .currentSummary("En attente d'une réponse de l'équipe démo.")
                .build());
        topicItemRepository.save(TopicItem.builder()
                .title("DEMO-DELTA")
                .state(TopicState.SNOOZED)
                .wakeUpAt(now.plusDays(1))
                .estimatedEffort(EffortEstimate.UNKNOWN)
                .currentSummary("Reporté à demain. Sujet de démonstration.")
                .build());
        topicItemRepository.save(TopicItem.builder()
                .title("DEMO-EPSILON")
                .state(TopicState.DONE)
                .estimatedEffort(EffortEstimate.QUICK_WIN)
                .currentSummary("Terminé. Sujet de démonstration.")
                .build());

        signalLogRepository.save(SignalLog.builder().topicId(alpha.getId())
                .rawContent("DEMO-ALPHA - Réponse courte à envoyer.").build());
        signalLogRepository.save(SignalLog.builder().topicId(beta.getId())
                .rawContent("DEMO-BETA - Travail de fond à planifier.").build());
        signalLogRepository.save(SignalLog.builder().topicId(gamma.getId())
                .rawContent("DEMO-GAMMA - En attente de l'équipe démo.").build());

        advisoryStateRepository.save(AdvisoryState.builder()
                .recommendationText("Commence par DEMO-ALPHA : c'est un quick-win.")
                .suggestedTopicId(alpha.getId())
                .reasoning("Données de démonstration (sandbox).")
                .computedAt(now)
                .build());
    }
}
