package com.agenda.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.ollama.OllamaChatModel;
import org.springframework.ai.ollama.api.OllamaApi;
import org.springframework.ai.ollama.api.OllamaChatOptions;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Accès au LLM local (Ollama) via Spring AI : appel structuré (sortie JSON contrainte par schéma),
 * choix du modèle et statut.
 */
@Component
public class LlmGateway {

    private static final Logger log = LoggerFactory.getLogger(LlmGateway.class);

    public record Message(String role, String content) {
        public static Message system(String content) { return new Message("system", content); }
        public static Message user(String content) { return new Message("user", content); }
        public static Message assistant(String content) { return new Message("assistant", content); }
    }

    public record Status(boolean available, String model, List<String> installed) {
    }

    /** Un morceau de la réponse streamée : un fragment de réflexion et/ou un fragment de texte (l'un ou l'autre peut être vide). */
    public record Chunk(String thinking, String content) {
        public Chunk {
            thinking = thinking == null ? "" : thinking;
            content = content == null ? "" : content;
        }

        public static Chunk thought(String text) { return new Chunk(text, ""); }
        public static Chunk text(String text) { return new Chunk("", text); }
    }

    private static final String THINKING = "thinking";
    private static final double STREAM_TEMPERATURE = 0.3;

    private final OllamaApi api;
    private final OllamaChatModel chatModel;
    private final OllamaProperties props;
    private final ObjectMapper json;
    /** Modèles dont Ollama a refusé le mode thinking : on ne le redemande plus (jusqu'au redémarrage). */
    private final Set<String> withoutThinking = ConcurrentHashMap.newKeySet();
    private volatile String selectedModel;

    public LlmGateway(OllamaProperties props, ObjectMapper json) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(props.timeout());
        this.api = OllamaApi.builder()
                .baseUrl(props.baseUrl())
                .restClientBuilder(RestClient.builder().requestFactory(factory))
                .build();
        // Pas de nouvelle tentative : en cas d'échec on bascule tout de suite en mode hors-ligne.
        this.chatModel = OllamaChatModel.builder()
                .ollamaApi(api)
                .retryTemplate(new RetryTemplate(RetryPolicy.withMaxRetries(0)))
                .build();
        this.props = props;
        this.json = json;
        this.selectedModel = props.model();
    }

    public void selectModel(String model) {
        this.selectedModel = model != null && !model.isBlank() ? model.trim() : null;
        log.info("Modèle sélectionné : {}", this.selectedModel != null ? this.selectedModel : "(auto)");
    }

    public String selectedModel() {
        return selectedModel;
    }

    public Status status() {
        try {
            var installed = installedModels();
            return new Status(true, pickModel(installed).orElse(null), installed);
        } catch (RuntimeException e) {
            return new Status(false, null, List.of());
        }
    }

    /**
     * Envoie la conversation et désérialise la réponse, contrainte par {@code schema}, en {@code type}.
     *
     * @throws LlmUnavailableException si Ollama est injoignable, sans modèle ou répond hors schéma
     */
    public <T> T chat(List<Message> messages, JsonNode schema, Class<T> type) {
        try {
            var model = pickModel(installedModels())
                    .orElseThrow(() -> new IllegalStateException("aucun modèle installé (ex. : ollama pull qwen2.5:7b)"));
            log.info("Appel Ollama ({})", model);
            var options = OllamaChatOptions.builder();
            options.model(model);
            options.temperature(0.0);
            options.numCtx(props.numCtx());
            options.keepAlive(props.keepAlive());
            options.outputSchema(schema.toString());
            var response = chatModel.call(new Prompt(messages.stream().map(LlmGateway::toSpringAi).toList(), options.build()));
            if (response == null || response.getResult() == null || response.getResult().getOutput().getText() == null) {
                throw new IllegalStateException("réponse vide");
            }
            return json.readValue(response.getResult().getOutput().getText(), type);
        } catch (RuntimeException e) {
            throw new LlmUnavailableException("Ollama indisponible : " + e.getMessage(), e);
        }
    }

    /**
     * Réponse en texte libre, streamée. Le thinking est demandé ; si le modèle ne le supporte pas (Ollama refuse la
     * requête avant le premier morceau), la même requête est relancée sans thinking et le modèle est mémorisé.
     * Aucun appel n'a lieu avant la souscription ; chaque morceau non vide est émis tel quel.
     * Le flux échoue avec {@link LlmUnavailableException} (injoignable, sans modèle, silence plus long que
     * {@code agenda.ollama.timeout}) ; annuler la souscription interrompt la génération.
     */
    public Flux<Chunk> stream(List<Message> messages) {
        return Flux.defer(() -> {
            String model;
            try {
                model = pickModel(installedModels())
                        .orElseThrow(() -> new IllegalStateException("aucun modèle installé (ex. : ollama pull qwen2.5:7b)"));
            } catch (RuntimeException e) {
                return Flux.error(new LlmUnavailableException("Ollama indisponible : " + e.getMessage(), e));
            }
            log.info("Appel Ollama en streaming ({})", model);
            var thinking = !withoutThinking.contains(model);
            var received = new AtomicBoolean();
            return rawStream(model, messages, thinking)
                    .doOnNext(_ -> received.set(true))
                    .onErrorResume(e -> {
                        if (thinking && !received.get() && thinkingRejected(e)) {
                            log.info("{} ne supporte pas le thinking : streaming sans réflexion", model);
                            withoutThinking.add(model);
                            return rawStream(model, messages, false).onErrorMap(LlmGateway::unavailable);
                        }
                        return Flux.error(unavailable(e));
                    });
        });
    }

    private Flux<Chunk> rawStream(String model, List<Message> messages, boolean thinking) {
        var options = OllamaChatOptions.builder();
        options.model(model);
        options.temperature(STREAM_TEMPERATURE);
        options.numCtx(props.numCtx());
        options.keepAlive(props.keepAlive());
        if (thinking) options.enableThinking();
        var prompt = new Prompt(messages.stream().map(LlmGateway::toSpringAi).toList(), options.build());
        return chatModel.stream(prompt)
                .timeout(props.timeout())
                .mapNotNull(LlmGateway::toChunk)
                .filter(c -> !c.thinking().isEmpty() || !c.content().isEmpty());
    }

    private static Chunk toChunk(ChatResponse response) {
        var result = response == null ? null : response.getResult();
        if (result == null) return null;
        var output = result.getOutput();
        Object thought = output == null ? null : output.getMetadata().get(THINKING);
        if (thought == null && result.getMetadata() != null) thought = result.getMetadata().get(THINKING);
        var text = output == null ? null : output.getText();
        return new Chunk(thought instanceof String s ? s : "", text == null ? "" : text);
    }

    /** Ollama répond 400 « … does not support thinking » aux modèles sans réflexion. */
    private static boolean thinkingRejected(Throwable error) {
        for (var e = error; e != null; e = e.getCause() == e ? null : e.getCause()) {
            if (e instanceof WebClientResponseException w
                    && (w.getStatusCode().value() == 400 || w.getResponseBodyAsString().toLowerCase().contains(THINKING))) {
                return true;
            }
            if (e.getMessage() != null && e.getMessage().toLowerCase().contains(THINKING)) return true;
        }
        return false;
    }

    private static LlmUnavailableException unavailable(Throwable e) {
        return e instanceof LlmUnavailableException u ? u : new LlmUnavailableException("Ollama indisponible : " + e.getMessage(), e);
    }

    private static org.springframework.ai.chat.messages.Message toSpringAi(Message message) {
        return switch (message.role()) {
            case "system" -> new SystemMessage(message.content());
            case "assistant" -> new AssistantMessage(message.content());
            default -> new UserMessage(message.content());
        };
    }

    private List<String> installedModels() {
        var tags = api.listModels();
        return tags == null || tags.models() == null ? List.of()
                : tags.models().stream().map(OllamaApi.Model::name).filter(n -> !n.contains("embed")).toList();
    }

    Optional<String> pickModel(List<String> installed) {
        return pickModel(selectedModel, props.preferred(), installed);
    }

    static Optional<String> pickModel(String configured, List<String> preferred, List<String> installed) {
        if (configured != null && !configured.isBlank()) {
            return Optional.of(configured);
        }
        return preferred.stream()
                .filter(installed::contains)
                .findFirst()
                .or(() -> installed.stream().filter(n -> !n.contains("embed")).findFirst());
    }
}
