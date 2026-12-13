package com.braindump.llmprovider.exception;

public final class LlmProviderUnavailableException extends LlmProviderException {

    public LlmProviderUnavailableException(String message) {
        super(message);
    }

    public LlmProviderUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
