package com.braindump.service;

import com.braindump.model.Dump;
import com.braindump.repository.DumpRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * La file des dumps et l'ordonnancement, sur un worker unique (jamais deux écritures en même temps) :
 *
 * <ol>
 *   <li>un dump arrive → enregistré {@code PENDING}, le worker est réveillé ;
 *   <li>le worker trie tous les dumps en attente en un lot (ids figés), puis reboucle tant qu'il en arrive ;
 *   <li>file vide → réflexion planifiée après {@code braindump.reflection-delay}, re-planifiée à chaque nouveau dump ;
 *   <li>Ollama indisponible → les dumps restent en file, nouvel essai après {@code braindump.retry-delay}.
 * </ol>
 *
 * Les champs d'ordonnancement ne sont modifiés que sur le worker ; les {@code volatile} servent à la barre d'état.
 */
@Service
public class DumpService {

    private static final Logger log = LoggerFactory.getLogger(DumpService.class);

    /** Après Terminer / Reporter au bouton : petite attente pour regrouper plusieurs clics en une réflexion. */
    private static final Duration AFTER_MANUAL_CHANGE = Duration.ofSeconds(3);

    private final DumpRepository dumps;
    private final TriageService triage;
    private final ReflectionService reflection;
    private final ScheduledExecutorService worker;
    private final Clock clock;
    private final Duration reflectionDelay;
    private final Duration retryDelay;

    private ScheduledFuture<?> reflectionTask;
    private ScheduledFuture<?> retryTask;

    /** Quelque chose a changé depuis la dernière réflexion réussie. */
    private boolean dirty;

    private volatile boolean reflecting;
    private volatile LocalDateTime reflectionAt;
    private volatile LocalDateTime nextRetryAt;
    private volatile String lastError;

    DumpService(
            DumpRepository dumps,
            TriageService triage,
            ReflectionService reflection,
            ScheduledExecutorService worker,
            Clock clock,
            @Value("${braindump.reflection-delay:20s}") Duration reflectionDelay,
            @Value("${braindump.retry-delay:60s}") Duration retryDelay) {
        this.dumps = dumps;
        this.triage = triage;
        this.reflection = reflection;
        this.worker = worker;
        this.clock = clock;
        this.reflectionDelay = reflectionDelay;
        this.retryDelay = retryDelay;
    }

    @EventListener(ApplicationReadyEvent.class)
    void resume() {
        var requeued = dumps.requeueInterrupted();
        if (requeued > 0) {
            log.info("{} dump(s) interrompu(s) remis en file", requeued);
        }
        wake();
    }

    public Dump submit(String content) {
        var dump = dumps.save(new Dump(content.strip(), LocalDateTime.now(clock)));
        wake();
        return dump;
    }

    public List<Dump> recent(int limit) {
        return dumps.findByOrderByIdDesc(Limit.of(limit));
    }

    public Dump retry(long id) {
        var dump = dumps.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (dump.getStatus() != Dump.Status.FAILED) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Ce dump n'est pas en échec");
        }

        dump.retry();
        dumps.save(dump);
        wake();
        return dump;
    }

    /** {@code /next} : réflexion tout de suite. */
    public void reflectNow() {
        worker.execute(() -> {
            dirty = true;
            scheduleReflection(Duration.ZERO);
        });
    }

    /** Après une action manuelle (terminer, reporter…) : la recommandation doit être revue. */
    public void reflectSoon() {
        worker.execute(() -> {
            dirty = true;
            scheduleReflection(AFTER_MANUAL_CHANGE);
        });
    }

    public void wake() {
        worker.execute(this::drain);
    }

    /**
     * Exécute {@code action} sur le worker, pipeline à l'arrêt (changement de base). 409 si un traitement est en cours.
     */
    public void exclusive(Runnable action) {
        if (reflecting || dumps.countByStatus(Dump.Status.PROCESSING) > 0) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Le pipeline travaille : réessaie dans un instant");
        }

        var task = worker.submit(() -> {
            stop();
            action.run();
        });
        try {
            task.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException r ? r : new IllegalStateException(e.getCause());
        }

        wake();
    }

    /** Annule tout ce qui est planifié et oublie l'état courant (à appeler sur le worker). */
    private void stop() {
        cancel(reflectionTask);
        cancel(retryTask);
        reflectionAt = null;
        nextRetryAt = null;
        lastError = null;
        dirty = false;
    }

    void drain() {
        cancel(retryTask);
        nextRetryAt = null;

        var triaged = false;
        for (var batch = pendingIds(); !batch.isEmpty(); batch = pendingIds()) {
            cancel(reflectionTask);
            reflectionAt = null;
            try {
                triage.triage(batch);
                triaged = true;
                lastError = null;
            } catch (LlmService.Unavailable e) {
                fail(e);
                return;
            } catch (LlmService.InvalidOutput e) {
                log.warn("Triage illisible : {}", e.getMessage());
                lastError = e.getMessage();
            } catch (RuntimeException e) {
                log.error("Triage en échec", e);
                fail(e);
                return;
            }
        }

        if (triaged) {
            dirty = true;
            scheduleReflection(reflectionDelay);
        } else if (dirty && reflectionAt == null) {
            scheduleReflection(Duration.ZERO);
        }
    }

    private void reflect() {
        reflectionAt = null;
        if (!pendingIds().isEmpty()) {
            drain();
            return;
        }

        reflecting = true;
        try {
            reflection.reflect();
            dirty = false;
            lastError = null;
        } catch (LlmService.InvalidOutput e) {
            log.warn("Réflexion illisible : {}", e.getMessage());
            lastError = e.getMessage();
        } catch (RuntimeException e) {
            fail(e);
        } finally {
            reflecting = false;
        }
    }

    private void fail(RuntimeException e) {
        lastError = e.getMessage();
        log.warn("{} : nouvel essai dans {} s", e.getMessage(), retryDelay.toSeconds());

        nextRetryAt = LocalDateTime.now(clock).plus(retryDelay);
        cancel(retryTask);
        retryTask = worker.schedule(this::drain, retryDelay.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void scheduleReflection(Duration delay) {
        cancel(reflectionTask);
        reflectionAt = LocalDateTime.now(clock).plus(delay);
        reflectionTask = worker.schedule(this::reflect, delay.toMillis(), TimeUnit.MILLISECONDS);
    }

    private List<Long> pendingIds() {
        return dumps.findByStatusOrderByIdAsc(Dump.Status.PENDING).stream()
                .map(Dump::getId)
                .toList();
    }

    private static void cancel(ScheduledFuture<?> task) {
        if (task != null) {
            task.cancel(false);
        }
    }

    public long pending() {
        return dumps.countByStatus(Dump.Status.PENDING);
    }

    public long processing() {
        return dumps.countByStatus(Dump.Status.PROCESSING);
    }

    public boolean reflecting() {
        return reflecting;
    }

    public LocalDateTime reflectionAt() {
        return reflectionAt;
    }

    public LocalDateTime nextRetryAt() {
        return nextRetryAt;
    }

    public String lastError() {
        return lastError;
    }
}
