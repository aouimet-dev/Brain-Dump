package com.agenda.assistant;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Exécute {@link AssistantService#stream} hors du thread de requête et relaie ses événements en SSE.
 *
 * <p>Fin du flux : {@code done} (succès) ou {@code error}, puis le flux est fermé. Si le client part (écriture
 * impossible, fermeture, délai de {@value #TIMEOUT_MINUTES} min dépassé), le prochain événement lève
 * {@link StreamAbortedException} et le traitement s'arrête ; rien n'est plus écrit.
 */
@Component
class AssistantStreamer {

    static final long TIMEOUT_MINUTES = 10;
    private static final Logger log = LoggerFactory.getLogger(AssistantStreamer.class);

    private final AssistantService assistant;
    private final ObjectMapper json;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    AssistantStreamer(AssistantService assistant, ObjectMapper json) {
        this.assistant = assistant;
        this.json = json;
    }

    SseEmitter open(String content) {
        var emitter = new SseEmitter(Duration.ofMinutes(TIMEOUT_MINUTES).toMillis());
        var gone = new AtomicBoolean();
        emitter.onCompletion(() -> gone.set(true));
        emitter.onTimeout(() -> gone.set(true));
        emitter.onError(_ -> gone.set(true));
        executor.execute(() -> run(content, emitter, gone));
        return emitter;
    }

    private void run(String content, SseEmitter emitter, AtomicBoolean gone) {
        try {
            var turn = assistant.stream(content, event -> send(emitter, gone, event));
            send(emitter, gone, new AssistantEvent.Done(turn));
            emitter.complete();
        } catch (StreamAbortedException e) {
            log.debug("Flux interrompu : {}", e.getMessage());
        } catch (RuntimeException e) {
            log.warn("Échec du traitement en streaming", e);
            try {
                send(emitter, gone, new AssistantEvent.Error(messageOf(e)));
                emitter.complete();
            } catch (StreamAbortedException ignored) {
                // le client est déjà parti
            }
        }
    }

    private void send(SseEmitter emitter, AtomicBoolean gone, AssistantEvent event) {
        if (gone.get()) throw new StreamAbortedException("client parti");
        try {
            emitter.send(SseEmitter.event().name(event.name()).data(json.writeValueAsString(event.payload())));
        } catch (IOException | IllegalStateException e) {
            gone.set(true);
            throw new StreamAbortedException("écriture impossible : " + e.getMessage(), e);
        }
    }

    private static String messageOf(RuntimeException e) {
        return e.getMessage() == null || e.getMessage().isBlank() ? "Erreur inattendue pendant le traitement du message." : e.getMessage();
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
