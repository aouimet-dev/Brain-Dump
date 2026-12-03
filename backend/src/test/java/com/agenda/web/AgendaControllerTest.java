package com.agenda.web;

import com.agenda.llm.OllamaClient;
import com.agenda.topic.Priority;
import com.agenda.topic.Topic;
import com.agenda.topic.TopicRepository;
import com.agenda.topic.TopicState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AgendaControllerTest {

    @Autowired MockMvc mvc;
    @Autowired TopicRepository topics;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean OllamaClient ollama;

    @BeforeEach
    void clean() {
        jdbc.update("delete from chat_messages");
        jdbc.update("delete from signal_logs");
        jdbc.update("delete from topic_items");
    }

    @Test
    void dashboardPutsTheMostImportantProjectFirstAndExplainsWhy() throws Exception {
        topics.save(new Topic("Normal"));
        var urgent = new Topic("Urgent");
        urgent.setPriority(Priority.HIGH);
        topics.save(urgent);

        mvc.perform(get("/api/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.next.topic.title").value("Urgent"))
                .andExpect(jsonPath("$.next.reasons[0]").value("Priorité haute"))
                .andExpect(jsonPath("$.queue[0].topic.title").value("Normal"));
    }

    @Test
    void waitingProjectWhoseWakeUpDateHasPassedComesBack() throws Exception {
        var t = new Topic("Revenu");
        t.park(TopicState.WAITING_ON_OTHER, "CSI", LocalDateTime.now().minusMinutes(1));
        topics.save(t);

        mvc.perform(get("/api/dashboard"))
                .andExpect(jsonPath("$.next.topic.title").value("Revenu"))
                .andExpect(jsonPath("$.waiting").isEmpty());
    }

    @Test
    void doneAndSnoozeButtons() throws Exception {
        var id = topics.save(new Topic("A")).getId();

        mvc.perform(patch("/api/topics/{id}/snooze", id).contentType(MediaType.APPLICATION_JSON).content("{\"days\":2}"))
                .andExpect(jsonPath("$.state").value("SNOOZED"));
        mvc.perform(patch("/api/topics/{id}/done", id)).andExpect(jsonPath("$.state").value("DONE"));
        assertThat(topics.findById(id).orElseThrow().getState()).isEqualTo(TopicState.DONE);
        mvc.perform(patch("/api/topics/{id}/done", 9999)).andExpect(status().isNotFound());
    }

    @Test
    void blankMessageIsRejected() throws Exception {
        mvc.perform(post("/api/assistant/messages").contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"  \"}"))
                .andExpect(status().isBadRequest());
    }
}
