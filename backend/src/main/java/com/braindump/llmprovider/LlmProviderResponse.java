package com.braindump.llmprovider;

import java.time.Duration;

public record LlmProviderResponse(String responseText, String modelName, Duration elapsedTime) {}
