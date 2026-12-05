package com.braindump;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.braindump.service.LlmService;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Démarre avec le vrai client Spring AI pointé vers un port fermé : câblage, statut, et échec immédiat (sans nouvelles
 * tentatives).
 */
@SpringBootTest
class ApplicationTest {

    @Autowired
    LlmService llm;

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
        var values = Map.<String, Object>of("now", "N", "calendar", "C", "categories", "Admin", "tasks", "{json}");

        var prompt = LlmService.prompt("triage", values);

        assertThat(prompt).contains("Maintenant : N", "Admin", "{json}").doesNotContain("{now}", "{tasks}");
    }
}
