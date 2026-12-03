package com.agenda.llm;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OllamaClientTest {

    private static final List<String> PREFERRED = List.of("qwen2.5:14b", "qwen2.5:7b", "qwen2.5:3b");

    @Test
    void picksTheBestInstalledModelForThisMachine() {
        assertThat(OllamaClient.pickModel("", PREFERRED, List.of("qwen2.5:3b", "qwen2.5:7b"))).contains("qwen2.5:7b");
    }

    @Test
    void configuredModelWins() {
        assertThat(OllamaClient.pickModel("llama3.1:8b", PREFERRED, List.of("qwen2.5:7b"))).contains("llama3.1:8b");
    }

    @Test
    void fallsBackToAnyChatModelButNeverAnEmbeddingModel() {
        assertThat(OllamaClient.pickModel(null, PREFERRED, List.of("nomic-embed-text", "phi4"))).contains("phi4");
        assertThat(OllamaClient.pickModel(null, PREFERRED, List.of())).isEmpty();
    }
}
