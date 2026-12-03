package com.agenda.client;

import com.agenda.config.OllamaProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
public class OllamaClient {

    private final RestClient restClient;
    private final OllamaProperties properties;
    private final ObjectMapper objectMapper;

    public OllamaClient(OllamaProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;

        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        factory.setReadTimeout(Duration.ofSeconds(properties.getTimeoutSeconds()));

        this.restClient = RestClient.builder()
                .baseUrl(properties.getBaseUrl())
                .requestFactory(factory)
                .build();
    }

    /**
     * Retourne le modèle configuré s'il est installé dans Ollama; sinon, découvre les modèles
     * installés via /api/tags et choisit le premier modèle de génération disponible.
     * En cas d'échec de la découverte, le modèle configuré est conservé.
     */
    String resolveModel() {
        String configured = properties.getModel();
        try {
            String response = restClient.get().uri("/api/tags").retrieve().body(String.class);
            if (response == null || response.isBlank()) {
                return configured;
            }

            List<String> installed = new ArrayList<>();
            JsonNode models = objectMapper.readTree(response).get("models");
            if (models != null && models.isArray()) {
                for (JsonNode model : models) {
                    JsonNode name = model.get("name");
                    if (name != null && !name.isNull()) {
                        installed.add(name.asText());
                    }
                }
            }

            if (installed.isEmpty() || installed.contains(configured)
                    || (configured != null && !configured.contains(":") && installed.contains(configured + ":latest"))) {
                return configured;
            }

            String fallback = installed.stream()
                    .filter(name -> !name.toLowerCase().contains("embed"))
                    .findFirst()
                    .orElse(installed.get(0));
            log.warn("Modèle Ollama '{}' introuvable; utilisation du modèle installé '{}' (disponibles: {})",
                    configured, fallback, installed);
            return fallback;
        } catch (Exception e) {
            log.warn("Impossible de découvrir les modèles Ollama via /api/tags: {}", e.getMessage());
            return configured;
        }
    }

    public String generate(String systemPrompt, String userPrompt) {
        String primaryModel = resolveModel();
        try {
            return generateWithModel(primaryModel, systemPrompt, userPrompt);
        } catch (Exception primaryError) {
            log.warn("Échec avec le modèle '{}': {}. Tentative de secours...", primaryModel, primaryError.getMessage());

            // Backup candidates in order of speed/reliability
            List<String> backupCandidates = List.of("gpt-oss:latest", "llama3.1:8b", "qwen3.8:27b");
            for (String backupModel : backupCandidates) {
                if (backupModel.equalsIgnoreCase(primaryModel)) continue;
                try {
                    log.info("Tentative de secours avec le modèle '{}'", backupModel);
                    return generateWithModel(backupModel, systemPrompt, userPrompt);
                } catch (Exception ignored) {
                }
            }

            log.error("Tous les modèles Ollama ont échoué.");
            throw new RuntimeException("Échec de l'appel au modèle Ollama: " + primaryError.getMessage(), primaryError);
        }
    }

    private String generateWithModel(String model, String systemPrompt, String userPrompt) throws Exception {
        Map<String, Object> requestBody = new HashMap<>();
        requestBody.put("model", model);
        requestBody.put("system", systemPrompt);
        requestBody.put("prompt", userPrompt);
        requestBody.put("stream", false);
        requestBody.put("format", "json");

        Map<String, Object> options = new HashMap<>();
        options.put("temperature", properties.getTemperature());
        requestBody.put("options", options);

        log.info("Appel Ollama (modèle: {})", model);

        String response = restClient.post()
                .uri("/api/generate")
                .contentType(MediaType.APPLICATION_JSON)
                .body(requestBody)
                .retrieve()
                .body(String.class);

        if (response == null || response.isBlank()) {
            throw new IllegalStateException("Réponse vide d'Ollama");
        }

        JsonNode rootNode = objectMapper.readTree(response);
        JsonNode responseTextNode = rootNode.get("response");
        if (responseTextNode == null || responseTextNode.isNull()) {
            throw new IllegalStateException("Le champ 'response' est manquant dans la sortie Ollama: " + response);
        }

        return responseTextNode.asText();
    }
}
