package com.braindump;

import com.braindump.service.LlmService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Démarre avec le vrai client Spring AI pointé vers un port fermé : câblage, statut, et échec immédiat (sans nouvelles tentatives). */
@SpringBootTest
class ApplicationTest {

    @Autowired LlmService llm;

    @Test
    void ollamaDownIsReportedAndFailsFast() {
        assertThat(llm.models().available()).isFalse();
        var start = System.nanoTime();
        assertThatThrownBy(() -> llm.call(LlmService.Role.TRIAGE, "s", "u", "{}", Object.class))
                .isInstanceOf(LlmService.Unavailable.class);
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(5_000);
    }

    @Test
    void promptsAreRenderedWithoutTemplateEngine() {
        var prompt = LlmService.prompt("triage", java.util.Map.of("now", "N", "calendar", "C", "categories", "Admin", "tasks", "{json}"));
        assertThat(prompt).contains("Maintenant : N", "Admin", "{json}").doesNotContain("{now}", "{tasks}");
    }
}
