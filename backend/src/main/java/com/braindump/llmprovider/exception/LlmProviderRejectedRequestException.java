package com.braindump.llmprovider.exception;

public final class LlmProviderRejectedRequestException extends LlmProviderException {

    public LlmProviderRejectedRequestException(String message) {
        super(message);
    }

    public LlmProviderRejectedRequestException(String message, Throwable cause) {
        super(message, cause);
    }
}
