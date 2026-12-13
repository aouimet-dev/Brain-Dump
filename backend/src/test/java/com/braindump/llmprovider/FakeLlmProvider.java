package com.braindump.llmprovider;

import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

public class FakeLlmProvider implements LlmProvider {

    private @Nullable LlmProviderRequest lastReceivedRequest;
    private List<String> preparedResponseChunks;

    public FakeLlmProvider(List<String> preparedResponseChunks) {
        this.preparedResponseChunks = preparedResponseChunks;
    }

    @Override
    public String providerDisplayName() {
        return getClass().getName();
    }

    @Override
    public LlmProviderResponse sendPrompt(LlmProviderRequest request, LlmProviderResponseListener responseListener) {
        lastReceivedRequest = request;

        StringBuilder responseText = new StringBuilder();
        for (String responseTextChunk : preparedResponseChunks) {
            responseListener.onResponseTextChunk(responseTextChunk);
            responseText.append(responseTextChunk);
        }

        return new LlmProviderResponse(responseText.toString(), "fake-model", Duration.ZERO);
    }

    public @Nullable LlmProviderRequest lastReceivedRequest() {
        return lastReceivedRequest;
    }
}
