package com.agenda.llm;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LlmGatewayTest {

    private static final List<String> PREFERRED = List.of("qwen2.5:14b", "qwen2.5:7b", "qwen2.5:3b");

    @Test
    void picksTheBestInstalledModelForThisMachine() {
        assertThat(LlmGateway.pickModel("", PREFERRED, List.of("qwen2.5:3b", "qwen2.5:7b"))).contains("qwen2.5:7b");
    }

    @Test
    void configuredModelWins() {
        assertThat(LlmGateway.pickModel("llama3.1:8b", PREFERRED, List.of("qwen2.5:7b"))).contains("llama3.1:8b");
    }

    @Test
    void fallsBackToAnyChatModelButNeverAnEmbeddingModel() {
        assertThat(LlmGateway.pickModel(null, PREFERRED, List.of("nomic-embed-text", "phi4"))).contains("phi4");
        assertThat(LlmGateway.pickModel(null, PREFERRED, List.of())).isEmpty();
    }

    @Test
    void canChangeSelectedModelAtRuntime() {
        var props = new OllamaProperties("http://localhost:11434", "qwen2.5:7b", PREFERRED, Duration.ofSeconds(120), "1h", 8192);
        var client = new LlmGateway(props, new ObjectMapper());
        assertThat(client.pickModel(List.of("qwen2.5:7b", "llama3.2:3b"))).contains("qwen2.5:7b");

        client.selectModel("llama3.2:3b");
        assertThat(client.selectedModel()).isEqualTo("llama3.2:3b");
        assertThat(client.pickModel(List.of("qwen2.5:7b", "llama3.2:3b"))).contains("llama3.2:3b");

        client.selectModel(null);
        assertThat(client.selectedModel()).isNull();
        assertThat(client.pickModel(List.of("qwen2.5:3b", "qwen2.5:7b"))).contains("qwen2.5:7b");
    }

    private record Reply(String reply) { }

    @Test
    void sendsSchemaAndOptionsToOllamaAndParsesTheStructuredReply() throws Exception {
        var chatBody = new java.util.concurrent.atomic.AtomicReference<String>();
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/api/tags", ex -> respond(ex, "{\"models\":[{\"name\":\"qwen2.5:7b\"},{\"name\":\"nomic-embed-text\"}]}"));
        server.createContext("/api/chat", ex -> {
            chatBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(ex, "{\"model\":\"qwen2.5:7b\",\"created_at\":\"2026-01-01T00:00:00Z\",\"done\":true,"
                    + "\"message\":{\"role\":\"assistant\",\"content\":\"{\\\"reply\\\":\\\"ok\\\"}\"}}");
        });
        server.start();
        try {
            var props = new OllamaProperties("http://localhost:" + server.getAddress().getPort(), "", PREFERRED,
                    Duration.ofSeconds(10), "1h", 4096);
            var gateway = new LlmGateway(props, new ObjectMapper());
            var schema = new ObjectMapper().readTree("{\"type\":\"object\",\"properties\":{\"reply\":{\"type\":\"string\"}}}");

            assertThat(gateway.status().installed()).containsExactly("qwen2.5:7b");
            var reply = gateway.chat(List.of(LlmGateway.Message.system("s"), LlmGateway.Message.user("u")), schema, Reply.class);

            assertThat(reply.reply()).isEqualTo("ok");
            assertThat(chatBody.get()).contains("\"model\":\"qwen2.5:7b\"", "\"keep_alive\":\"1h\"", "\"num_ctx\":4096",
                    "\"temperature\":0", "\"format\":{", "\"role\":\"system\"", "\"role\":\"user\"");
        } finally {
            server.stop(0);
        }
    }

    private static String line(String thinking, String content, boolean done) {
        return "{\"model\":\"qwen3:8b\",\"created_at\":\"2026-01-01T00:00:00Z\",\"message\":{\"role\":\"assistant\",\"content\":\""
                + content + "\"" + (thinking == null ? "" : ",\"thinking\":\"" + thinking + "\"") + "},\"done\":" + done
                + (done ? ",\"done_reason\":\"stop\"" : "") + "}\n";
    }

    private static void respondStream(com.sun.net.httpserver.HttpExchange ex, String... lines) throws java.io.IOException {
        ex.getResponseHeaders().add("Content-Type", "application/x-ndjson");
        ex.sendResponseHeaders(200, 0);
        for (var l : lines) {
            ex.getResponseBody().write(l.getBytes(StandardCharsets.UTF_8));
            ex.getResponseBody().flush();
        }
        ex.close();
    }

    @Test
    void streamsThinkingAndContentSeparatelyAndAsksOllamaToThink() throws Exception {
        var bodies = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/api/tags", ex -> respond(ex, "{\"models\":[{\"name\":\"qwen3:8b\"}]}"));
        server.createContext("/api/chat", ex -> {
            bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respondStream(ex, line("Je réfléchis", "", false), line(" encore", "", false), line(null, "Salut", false),
                    line(null, " toi", false), line(null, "", true));
        });
        server.start();
        try {
            var gateway = new LlmGateway(new OllamaProperties("http://localhost:" + server.getAddress().getPort(), "", PREFERRED,
                    Duration.ofSeconds(10), "1h", 4096), new ObjectMapper());

            var chunks = gateway.stream(List.of(LlmGateway.Message.system("s"), LlmGateway.Message.user("u"))).collectList().block();

            assertThat(chunks).containsExactly(LlmGateway.Chunk.thought("Je réfléchis"), LlmGateway.Chunk.thought(" encore"),
                    LlmGateway.Chunk.text("Salut"), LlmGateway.Chunk.text(" toi"));
            assertThat(bodies).singleElement().satisfies(b -> assertThat(b).contains("\"model\":\"qwen3:8b\"", "\"stream\":true",
                    "\"think\":true", "\"keep_alive\":\"1h\"", "\"num_ctx\":4096"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void retriesWithoutThinkingWhenTheModelRejectsItThenStopsAskingForIt() throws Exception {
        var bodies = new java.util.concurrent.CopyOnWriteArrayList<String>();
        var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/api/tags", ex -> respond(ex, "{\"models\":[{\"name\":\"qwen2.5:7b\"}]}"));
        server.createContext("/api/chat", ex -> {
            var body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            bodies.add(body);
            if (body.contains("\"think\"")) {
                var error = "{\"error\":\"\\\"qwen2.5:7b\\\" does not support thinking\"}".getBytes(StandardCharsets.UTF_8);
                ex.getResponseHeaders().add("Content-Type", "application/json");
                ex.sendResponseHeaders(400, error.length);
                ex.getResponseBody().write(error);
                ex.close();
                return;
            }
            respondStream(ex, line(null, "Salut", false), line(null, "", true));
        });
        server.start();
        try {
            var gateway = new LlmGateway(new OllamaProperties("http://localhost:" + server.getAddress().getPort(), "", PREFERRED,
                    Duration.ofSeconds(10), "1h", 4096), new ObjectMapper());
            var messages = List.of(LlmGateway.Message.user("u"));

            assertThat(gateway.stream(messages).collectList().block()).containsExactly(LlmGateway.Chunk.text("Salut"));
            assertThat(bodies).hasSize(2);
            assertThat(bodies.get(0)).contains("\"think\":true");
            assertThat(bodies.get(1)).doesNotContain("\"think\"");

            // Mémorisé : la requête suivante ne demande plus le thinking.
            assertThat(gateway.stream(messages).collectList().block()).containsExactly(LlmGateway.Chunk.text("Salut"));
            assertThat(bodies).hasSize(3);
            assertThat(bodies.get(2)).doesNotContain("\"think\"");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void streamingFromAnUnreachableOllamaFailsWithLlmUnavailable() {
        var gateway = new LlmGateway(new OllamaProperties("http://localhost:1", "", PREFERRED, Duration.ofSeconds(2), "1h", 8192),
                new ObjectMapper());
        assertThatThrownBy(() -> gateway.stream(List.of(LlmGateway.Message.user("u"))).collectList().block())
                .isInstanceOf(LlmUnavailableException.class);
    }

    @Test
    void unreachableOllamaIsReportedAsLlmUnavailable() {
        var props = new OllamaProperties("http://localhost:1", "", PREFERRED, Duration.ofSeconds(2), "1h", 8192);
        var gateway = new LlmGateway(props, new ObjectMapper());
        assertThat(gateway.status().available()).isFalse();
        assertThatThrownBy(() -> gateway.chat(List.of(LlmGateway.Message.user("u")), new ObjectMapper().createObjectNode(), Reply.class))
                .isInstanceOf(LlmUnavailableException.class);
    }

    private static void respond(com.sun.net.httpserver.HttpExchange ex, String body) throws java.io.IOException {
        var bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }
}
