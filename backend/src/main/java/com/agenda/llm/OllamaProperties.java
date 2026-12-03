package com.agenda.llm;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;
import java.util.List;

/**
 * @param model     modèle imposé ; vide = premier modèle installé de {@code preferred}
 * @param preferred ordre de préférence : du meilleur compromis qualité/vitesse aux plus légers,
 *                  pour qu'un même build tourne sur un Mac puissant comme sur un portable 6 Go de VRAM
 */
@ConfigurationProperties("agenda.ollama")
public record OllamaProperties(
        @DefaultValue("http://localhost:11434") String baseUrl,
        @DefaultValue("") String model,
        @DefaultValue({"qwen2.5:14b", "qwen3:14b", "qwen2.5:7b", "qwen3:8b", "llama3.1:8b", "mistral:7b",
                "gemma3:4b", "qwen3:4b", "qwen2.5:3b", "llama3.2:3b"}) List<String> preferred,
        @DefaultValue("120s") Duration timeout,
        @DefaultValue("1h") String keepAlive,
        @DefaultValue("8192") int numCtx) {
}
