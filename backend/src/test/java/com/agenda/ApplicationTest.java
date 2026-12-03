package com.agenda;

import com.agenda.llm.OllamaClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/** Démarre l'application avec le vrai client Ollama (pointé vers un port fermé). */
@SpringBootTest(properties = "agenda.ollama.base-url=http://localhost:1")
class ApplicationTest {

    @Autowired OllamaClient ollama;

    @Test
    void startsAndReportsOllamaAsUnavailable() {
        assertThat(ollama.status().available()).isFalse();
    }
}
