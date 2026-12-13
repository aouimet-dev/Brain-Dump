package com.braindump.llmprovider.exception;

public abstract sealed class LlmProviderException extends RuntimeException
        permits LlmProviderUnavailableException, LlmProviderRejectedRequestException {

    LlmProviderException(String message) {
        super(message);
    }

    LlmProviderException(String message, Throwable cause) {
        super(message, cause);
    }
}
