package com.agenda.llm;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Appels REST minimalistes à Ollama ({@code /api/chat} avec sortie JSON contrainte par schéma). */
@Component
public class OllamaClient {

    private static final Logger log = LoggerFactory.getLogger(OllamaClient.class);

    public record Message(String role, String content) {
        public static Message system(String content) { return new Message("system", content); }
        public static Message user(String content) { return new Message("user", content); }
        public static Message assistant(String content) { return new Message("assistant", content); }
    }

    public record Status(boolean available, String model, List<String> installed) {
    }

    private record Tags(List<Tag> models) { }
    private record Tag(String name) { }
    private record ChatResponse(Message message) { }

    private final RestClient http;
    private final OllamaProperties props;
    private final ObjectMapper json;
    private volatile String selectedModel;

    public OllamaClient(OllamaProperties props, ObjectMapper json) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(3));
        factory.setReadTimeout(props.timeout());
        this.http = RestClient.builder().baseUrl(props.baseUrl()).requestFactory(factory).build();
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
            var response = http.post().uri("/api/chat")
                    .body(Map.of(
                            "model", model,
                            "messages", messages,
                            "stream", false,
                            "format", schema,
                            "keep_alive", props.keepAlive(),
                            "options", Map.of("temperature", 0, "num_ctx", props.numCtx())))
                    .retrieve()
                    .body(ChatResponse.class);
            if (response == null || response.message() == null) {
                throw new IllegalStateException("réponse vide");
            }
            return json.readValue(response.message().content(), type);
        } catch (RuntimeException e) {
            throw new LlmUnavailableException("Ollama indisponible : " + e.getMessage(), e);
        }
    }

    private List<String> installedModels() {
        var tags = http.get().uri("/api/tags").retrieve().body(Tags.class);
        return tags == null || tags.models() == null ? List.of()
                : tags.models().stream().map(Tag::name).filter(n -> !n.contains("embed")).toList();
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
