package com.agenda.controller;

import com.agenda.client.OllamaClient;
import com.agenda.dto.SignalRequestDto;
import com.agenda.model.EffortEstimate;
import com.agenda.model.SignalLog;
import com.agenda.model.TopicItem;
import com.agenda.model.TopicState;
import com.agenda.repository.SignalLogRepository;
import com.agenda.repository.TopicItemRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AgendaControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TopicItemRepository topicItemRepository;

    @Autowired
    private SignalLogRepository signalLogRepository;

    @Autowired
    private ObjectMapper objectMapper;

    @MockitoBean
    private OllamaClient ollamaClient;

    @BeforeEach
    void setup() {
        topicItemRepository.deleteAll();
        signalLogRepository.deleteAll();
    }

    @Test
    void testGetDashboard() throws Exception {
        topicItemRepository.save(TopicItem.builder()
                .title("BAKEOUT")
                .state(TopicState.ACTIONABLE)
                .estimatedEffort(EffortEstimate.QUICK_WIN)
                .currentSummary("En cours de test")
                .build());

        mockMvc.perform(get("/api/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actionableTopics").isArray())
                .andExpect(jsonPath("$.actionableTopics[0].title").value("BAKEOUT"));
    }

    @Test
    void testPostSignal() throws Exception {
        String mockedJsonResponse = """
            {
              "targetTopicTitle": "BIG",
              "topicState": "WAITING_ON_OTHER",
              "waitingOn": "CSI",
              "wakeUpDate": "2026-12-08T09:00:00",
              "estimatedEffort": "UNKNOWN",
              "updatedSummary": "En pause CSI",
              "contextTags": ["csi"],
              "recommendationText": "BIG en pause, passe à autre chose.",
              "suggestedTopicTitle": "BIG",
              "reasoning": "Bloqué"
            }
            """;
        when(ollamaClient.generate(anyString(), anyString())).thenReturn(mockedJsonResponse);

        SignalRequestDto request = new SignalRequestDto("Pas de dispo cette semaine pour CSI sur BIG");

        mockMvc.perform(post("/api/signals")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.analysis.targetTopicTitle").value("BIG"))
                .andExpect(jsonPath("$.dashboard.waitingTopics[0].title").value("BIG"));
    }

    @Test
    void testMarkDone() throws Exception {
        TopicItem topic = topicItemRepository.save(TopicItem.builder()
                .title("Test Task")
                .state(TopicState.ACTIONABLE)
                .build());

        mockMvc.perform(patch("/api/topics/" + topic.getId() + "/done"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("DONE"));
    }

    @Test
    void testSnoozeTopic() throws Exception {
        TopicItem topic = topicItemRepository.save(TopicItem.builder()
                .title("Snooze Task")
                .state(TopicState.ACTIONABLE)
                .build());

        mockMvc.perform(patch("/api/topics/" + topic.getId() + "/snooze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"days\": 2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.state").value("SNOOZED"))
                .andExpect(jsonPath("$.wakeUpAt").isNotEmpty());
    }

    @Test
    void testGetTopicSignals() throws Exception {
        TopicItem topic = topicItemRepository.save(TopicItem.builder()
                .title("Signals Task")
                .state(TopicState.ACTIONABLE)
                .build());
        signalLogRepository.save(SignalLog.builder().topicId(topic.getId()).rawContent("premier signal").build());
        signalLogRepository.save(SignalLog.builder().topicId(topic.getId()).rawContent("second signal").build());

        mockMvc.perform(get("/api/topics/" + topic.getId() + "/signals"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].topicTitle").value("Signals Task"));
    }

    @Test
    void testDeleteTopic() throws Exception {
        TopicItem topic = topicItemRepository.save(TopicItem.builder()
                .title("Delete Task")
                .state(TopicState.ACTIONABLE)
                .build());

        mockMvc.perform(delete("/api/topics/" + topic.getId()))
                .andExpect(status().isNoContent());
    }
}
