package com.agenda.llm;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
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

    @Test
    void canChangeSelectedModelAtRuntime() {
        var props = new OllamaProperties("http://localhost:11434", "qwen2.5:7b", PREFERRED, Duration.ofSeconds(120), "1h", 8192);
        var client = new OllamaClient(props, new ObjectMapper());
        assertThat(client.pickModel(List.of("qwen2.5:7b", "llama3.2:3b"))).contains("qwen2.5:7b");

        client.selectModel("llama3.2:3b");
        assertThat(client.selectedModel()).isEqualTo("llama3.2:3b");
        assertThat(client.pickModel(List.of("qwen2.5:7b", "llama3.2:3b"))).contains("llama3.2:3b");

        client.selectModel(null);
        assertThat(client.selectedModel()).isNull();
        assertThat(client.pickModel(List.of("qwen2.5:3b", "qwen2.5:7b"))).contains("qwen2.5:7b");
    }
}
