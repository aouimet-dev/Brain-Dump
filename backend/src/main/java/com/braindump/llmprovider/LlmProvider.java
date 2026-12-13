package com.braindump.llmprovider;

public interface LlmProvider {

    String providerDisplayName();

    LlmProviderResponse sendPrompt(LlmProviderRequest request, LlmProviderResponseListener responseListener);
}
