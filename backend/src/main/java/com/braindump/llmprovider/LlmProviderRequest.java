package com.braindump.llmprovider;

import org.jspecify.annotations.Nullable;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

public record LlmProviderRequest(
        @Nullable String systemPrompt,
        String userPrompt,
        @Nullable String expectedJsonSchema) {

    public LlmProviderRequest {
        Assert.hasText(userPrompt, "userPrompt must not be blank");

        systemPrompt = StringUtils.hasText(systemPrompt) ? systemPrompt : null;
        expectedJsonSchema = StringUtils.hasText(expectedJsonSchema) ? expectedJsonSchema : null;
    }
}
