package com.agenda.assistant;

import com.agenda.assistant.Extraction.Mention;
import com.agenda.llm.LlmGateway;
import com.agenda.llm.LlmGateway.Chunk;
import com.agenda.llm.LlmUnavailableException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Le format SSE de {@code POST /api/assistant/messages/stream}, tel que le frontend le lira. */
@SpringBootTest
@AutoConfigureMockMvc
class AssistantStreamControllerTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean LlmGateway ollama;

    @BeforeEach
    void clean() {
        jdbc.update("delete from chat_messages");
        jdbc.update("delete from signal_logs");
        jdbc.update("delete from topic_items");
    }

    private record Sse(String name, String data) { }

    private List<Sse> stream(String body) throws Exception {
        MvcResult started = mvc.perform(post("/api/assistant/messages/stream")
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM).content(body))
                .andExpect(request().asyncStarted())
                .andReturn();
        started.getAsyncResult(10_000); // attend la fin du flux
        assertThat(started.getResponse().getContentType()).startsWith("text/event-stream");
        var events = new ArrayList<Sse>();
        for (var block : started.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8).split("\n\n")) {
            String name = null, data = null;
            for (var line : block.split("\n")) {
                if (line.startsWith("event:")) name = line.substring(6).strip();
                if (line.startsWith("data:")) data = line.substring(5).strip();
            }
            if (name != null) events.add(new Sse(name, data));
        }
        return events;
    }

    @Test
    void emitsStepThinkingTokenThenDoneWithTheFinalTurn() throws Exception {
        when(ollama.chat(any(), any(), eq(Extraction.class)))
                .thenReturn(new Extraction(false, List.of(new Mention("Zeta", "Lancer Zeta", null, null))));
        when(ollama.stream(any())).thenReturn(Flux.just(Chunk.thought("Je réfléchis."), Chunk.text("C'est "), Chunk.text("noté.")));

        var events = stream("{\"content\":\"Je commence Zeta\"}");

        assertThat(events).extracting(Sse::name).containsExactly(
                "step", "step", "step", "step", "thinking", "token", "token", "done");
        assertThat(events.getFirst().data()).isEqualTo("{\"text\":\"Je cherche les projets dont tu parles…\"}");
        assertThat(events.get(4).data()).isEqualTo("{\"text\":\"Je réfléchis.\"}");
        assertThat(events.get(5).data()).isEqualTo("{\"text\":\"C'est \"}");
        var done = events.getLast().data();
        assertThat(done).contains("\"messages\":[", "\"dashboard\":{", "\"content\":\"Je commence Zeta\"",
                "\"content\":\"C'est noté.\"", "\"kind\":\"CREATED\"");
    }

    @Test
    void anUnexpectedFailureEndsTheStreamWithAnErrorEvent() throws Exception {
        when(ollama.chat(any(), any(), eq(Extraction.class))).thenThrow(new IllegalStateException("boom"));

        var events = stream("{\"content\":\"Je commence Zeta\"}");

        assertThat(events).extracting(Sse::name).containsExactly("step", "error");
        assertThat(events.getLast().data()).isEqualTo("{\"message\":\"boom\"}");
    }

    @Test
    void withoutOllamaTheOfflineAnswerArrivesAsDone() throws Exception {
        when(ollama.chat(any(), any(), eq(Extraction.class))).thenThrow(new LlmUnavailableException("down", null));

        var events = stream("{\"content\":\"ABR - relire la PR\"}");

        assertThat(events).extracting(Sse::name).containsExactly("step", "step", "step", "token", "done");
        assertThat(events.getLast().data()).contains(OfflineInterpreter.REPLY);
    }

    @Test
    void blankContentIsRejectedLikeTheNonStreamedEndpoint() throws Exception {
        mvc.perform(post("/api/assistant/messages/stream")
                        .contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM).content("{\"content\":\"  \"}"))
                .andExpect(status().isBadRequest());
    }
}
