package com.agenda.controller;

import com.agenda.client.OllamaClient;
import com.agenda.model.AppMode;
import com.agenda.model.TopicItem;
import com.agenda.model.TopicState;
import com.agenda.repository.TopicItemRepository;
import com.agenda.service.SettingsService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class SettingsControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private SettingsService settingsService;

    @Autowired
    private TopicItemRepository topicItemRepository;

    @MockitoBean
    private OllamaClient ollamaClient;

    @AfterEach
    void backToProduction() {
        settingsService.setMode(AppMode.PRODUCTION);
    }

    @Test
    void defaultModeIsProduction() throws Exception {
        mockMvc.perform(get("/api/settings/mode"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("PRODUCTION"));
    }

    @Test
    void sandboxIsIsolatedFromProduction() throws Exception {
        topicItemRepository.deleteAll();
        topicItemRepository.save(TopicItem.builder().title("PROD-ONLY").state(TopicState.ACTIONABLE).build());

        mockMvc.perform(put("/api/settings/mode")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"TEST_SANDBOX\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("TEST_SANDBOX"));

        assertThat(topicItemRepository.findAll()).extracting(TopicItem::getTitle)
                .isNotEmpty()
                .doesNotContain("PROD-ONLY")
                .allMatch(t -> t.startsWith("DEMO-"));

        mockMvc.perform(post("/api/settings/sandbox/reset")).andExpect(status().isNoContent());
        assertThat(topicItemRepository.count()).isZero();

        mockMvc.perform(post("/api/settings/sandbox/seed")).andExpect(status().isNoContent());
        assertThat(topicItemRepository.count()).isGreaterThan(0);

        mockMvc.perform(put("/api/settings/mode")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"PRODUCTION\"}"))
                .andExpect(status().isOk());

        assertThat(topicItemRepository.findAll()).extracting(TopicItem::getTitle).containsExactly("PROD-ONLY");
        topicItemRepository.deleteAll();
    }

    @Test
    void resetAndSeedAreRejectedInProduction() throws Exception {
        mockMvc.perform(post("/api/settings/sandbox/reset")).andExpect(status().isConflict());
        mockMvc.perform(post("/api/settings/sandbox/seed")).andExpect(status().isConflict());
    }
}
