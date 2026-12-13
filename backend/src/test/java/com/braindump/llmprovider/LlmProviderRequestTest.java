package com.braindump.llmprovider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class LlmProviderRequestTest {

    private static final String SYSTEM_PROMPT = "Any system prompt";
    private static final String USER_PROMPT = "Any user prompt";
    private static final String JSON_SCHEMA = """
            {
                "type": "object"
            }
            """;

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "  ")
    void missingSystemPromptBecomesNull(String systemPrompt) {
        LlmProviderRequest request = new LlmProviderRequest(systemPrompt, USER_PROMPT, null);
        assertThat(request.systemPrompt()).isNull();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "  ")
    void missingExpectedJsonSchemaBecomesNull(String expectedJsonSchema) {
        LlmProviderRequest request = new LlmProviderRequest(null, USER_PROMPT, expectedJsonSchema);
        assertThat(request.expectedJsonSchema()).isNull();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = "  ")
    void missingUserPromptIsRejected(String userPrompt) {
        assertThatThrownBy(() -> new LlmProviderRequest(null, userPrompt, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void providedValuesAreKeptUnchanged() {
        LlmProviderRequest request = new LlmProviderRequest(SYSTEM_PROMPT, USER_PROMPT, JSON_SCHEMA);

        assertThat(request.systemPrompt()).isEqualTo(SYSTEM_PROMPT);
        assertThat(request.userPrompt()).isEqualTo(USER_PROMPT);
        assertThat(request.expectedJsonSchema()).isEqualTo(JSON_SCHEMA);
    }
}
