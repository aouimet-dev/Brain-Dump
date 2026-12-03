package com.agenda.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConfigurationProperties(prefix = "agenda.ollama")
@Data
public class OllamaProperties {
    private String baseUrl = "http://localhost:11434";
    private String model = "gpt-oss:latest";
    private double temperature = 0.0;
    private int timeoutSeconds = 120;
    /** Durée de maintien du modèle en mémoire après un appel (évite le rechargement à froid). */
    private String keepAlive = "1h";
    /** Taille de contexte demandée; la valeur par défaut du modèle (ex: 131072) est inutilement lente. */
    private int numCtx = 8192;
}
