package com.agenda.settings;

import com.agenda.config.AppMode;
import com.agenda.llm.OllamaClient;
import com.agenda.topic.Topic;
import com.agenda.topic.TopicRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SettingsControllerTest {

    @Autowired MockMvc mvc;
    @Autowired SettingsService settings;
    @Autowired TopicRepository topics;
    @MockitoBean OllamaClient ollama;

    @AfterEach
    void backToProduction() {
        settings.switchTo(AppMode.PRODUCTION);
    }

    @Test
    void sandboxIsIsolatedFromProduction() throws Exception {
        mvc.perform(get("/api/settings/mode")).andExpect(jsonPath("$.mode").value("PRODUCTION"));
        topics.deleteAll();
        topics.save(new Topic("PROD-ONLY"));

        mvc.perform(put("/api/settings/mode").contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"TEST_SANDBOX\"}"))
                .andExpect(jsonPath("$.mode").value("TEST_SANDBOX"));
        mvc.perform(post("/api/settings/sandbox/seed")).andExpect(status().isNoContent());
        assertThat(topics.findAll()).extracting(Topic::getTitle).allMatch(t -> t.startsWith("DEMO-"));

        settings.switchTo(AppMode.PRODUCTION);
        assertThat(topics.findAll()).extracting(Topic::getTitle).containsExactly("PROD-ONLY");
    }

    @Test
    void massOperationsAreRefusedOutsideSandbox() throws Exception {
        mvc.perform(post("/api/settings/sandbox/reset")).andExpect(status().isConflict());
        mvc.perform(post("/api/settings/sandbox/seed")).andExpect(status().isConflict());
    }

    @Test
    void canSelectLlmModel() throws Exception {
        when(ollama.status()).thenReturn(new OllamaClient.Status(true, "qwen2.5:14b", List.of("qwen2.5:7b", "qwen2.5:14b")));

        mvc.perform(put("/api/settings/llm/model")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"qwen2.5:14b\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.available").value(true))
                .andExpect(jsonPath("$.model").value("qwen2.5:14b"));

        verify(ollama).selectModel("qwen2.5:14b");
    }
}
