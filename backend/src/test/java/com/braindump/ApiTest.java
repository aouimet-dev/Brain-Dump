package com.braindump;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.braindump.config.DataSourceConfig.Mode;
import com.braindump.dto.Reflection;
import com.braindump.dto.Triage;
import com.braindump.model.Task;
import com.braindump.repository.DumpRepository;
import com.braindump.repository.RecommendationRepository;
import com.braindump.repository.TaskRepository;
import com.braindump.service.DumpService;
import com.braindump.service.LlmService;
import com.braindump.service.SettingsService;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

/** Contrats HTTP : dumps, actions manuelles, tableau de bord, mode test par copie de la vraie base. */
@SpringBootTest
@AutoConfigureMockMvc
class ApiTest {

    @Autowired
    MockMvc mvc;

    @Autowired
    TaskRepository tasks;

    @Autowired
    DumpRepository dumpRepository;

    @Autowired
    RecommendationRepository recommendations;

    @Autowired
    DumpService dumps;

    @Autowired
    SettingsService settings;

    @MockitoSpyBean
    LlmService llm;

    @BeforeEach
    void clean() {
        doReturn(new Triage(List.of()))
                .when(llm)
                .call(eq(LlmService.Role.TRIAGE), anyString(), anyString(), anyString(), any());
        doReturn(new Reflection("", List.of(), null, "", List.of()))
                .when(llm)
                .call(eq(LlmService.Role.REFLECTION), anyString(), anyString(), anyString(), any());
        Await.exclusive(dumps, () -> {
            settings.switchTo(Mode.REAL);
            recommendations.deleteAll();
            dumpRepository.deleteAll();
            tasks.deleteAll();
        });
    }

    @AfterEach
    void backToRealDatabase() {
        Await.exclusive(dumps, () -> settings.switchTo(Mode.REAL));
    }

    @Test
    void aDumpIsAcceptedImmediatelyAndAppearsInTheFeed() throws Exception {
        mvc.perform(post("/api/dumps")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"  appeler le garage  \"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.content").value("appeler le garage"));

        mvc.perform(post("/api/dumps").contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"  \"}"))
                .andExpect(status().isBadRequest());

        mvc.perform(get("/api/dumps")).andExpect(jsonPath("$[0].content").value("appeler le garage"));
    }

    @Test
    void dashboardShowsQuickWinsWaitingAndStatus() throws Exception {
        var now = LocalDateTime.now();
        var quick = new Task("Payer la facture", "Finances", now);
        quick.setQuick(true);
        tasks.save(quick);

        tasks.save(new Task("Écrire le rapport", "Travail", now));

        var waiting = new Task("Estimé", "Travail", now);
        waiting.waitFor("Paul", now.plusDays(2), now);
        tasks.save(waiting);

        mvc.perform(get("/api/dashboard"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.quickWins[0].title").value("Payer la facture"))
                .andExpect(jsonPath("$.todo[0].title").value("Écrire le rapport"))
                .andExpect(jsonPath("$.waiting[0].waitingOn").value("Paul"))
                .andExpect(jsonPath("$.categories[0].name").value("Travail"))
                .andExpect(jsonPath("$.agenda[0].kind").value("WAKE_UP"))
                .andExpect(jsonPath("$.status.mode").value("REAL"));
    }

    @Test
    void manualActions() throws Exception {
        var task = tasks.save(new Task("Appeler le garage", null, LocalDateTime.now()));
        var url = "/api/tasks/" + task.getId();

        mvc.perform(patch(url)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"category\":\"Auto\",\"quick\":true}"))
                .andExpect(jsonPath("$.category").value("Auto"))
                .andExpect(jsonPath("$.quick").value(true));

        mvc.perform(patch(url + "/snooze")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"days\":2}"))
                .andExpect(jsonPath("$.status").value("WAITING"));

        mvc.perform(patch(url + "/reopen")).andExpect(jsonPath("$.status").value("TODO"));

        mvc.perform(patch(url + "/done")).andExpect(jsonPath("$.status").value("DONE"));

        mvc.perform(delete(url)).andExpect(status().isNoContent());
        mvc.perform(patch(url + "/done")).andExpect(status().isNotFound());
    }

    @Test
    void testModeWorksOnACopyAndNeverTouchesTheRealDatabase() throws Exception {
        tasks.save(new Task("Vraie tâche", "Travail", LocalDateTime.now()));

        mvc.perform(put("/api/settings/mode")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"TEST\"}"))
                .andExpect(jsonPath("$.mode").value("TEST"))
                .andExpect(jsonPath("$.testCopiedAt").isNotEmpty());
        mvc.perform(get("/api/dashboard")).andExpect(jsonPath("$.todo[0].title").value("Vraie tâche"));

        tasks.save(new Task("Tâche de test", "Travail", LocalDateTime.now()));
        assertThat(tasks.count()).isEqualTo(2);

        mvc.perform(post("/api/settings/test/reset"))
                .andExpect(jsonPath("$.mode").value("TEST"));
        assertThat(tasks.count()).as("la copie est refaite").isEqualTo(1);

        tasks.save(new Task("Encore un test", "Travail", LocalDateTime.now()));

        mvc.perform(put("/api/settings/mode")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"mode\":\"REAL\"}"))
                .andExpect(jsonPath("$.mode").value("REAL"))
                .andExpect(jsonPath("$.testCopiedAt").isEmpty());
        assertThat(tasks.findAll()).extracting(Task::getTitle).containsExactly("Vraie tâche");

        mvc.perform(post("/api/settings/test/reset")).andExpect(status().isConflict());
    }

    @Test
    void modelsCanBeChosenPerRole() throws Exception {
        mvc.perform(put("/api/settings/llm/reflection")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"qwen3:14b\"}"))
                .andExpect(jsonPath("$.reflection").value("qwen3:14b"));

        mvc.perform(put("/api/settings/llm/reflection")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"model\":\"\"}"))
                .andExpect(status().isOk());

        mvc.perform(get("/api/settings/llm")).andExpect(jsonPath("$.available").value(false));
    }
}
