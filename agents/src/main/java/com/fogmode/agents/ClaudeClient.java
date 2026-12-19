package com.fogmode.agents;

/**
 * Abstraction for invoking Claude so unit tests can inject failures, timeouts, or malformed responses.
 */
public interface ClaudeClient {
    boolean isLiveConfigured();
    String getConfiguredModel();
    String call(String systemPrompt, String userJsonPayload) throws ClaudeApiException;

    class ClaudeApiException extends Exception {
        private final boolean retryable;

        public ClaudeApiException(String message, boolean retryable) {
            super(message);
            this.retryable = retryable;
        }

        public ClaudeApiException(String message, Throwable cause, boolean retryable) {
            super(message, cause);
            this.retryable = retryable;
        }

        public boolean isRetryable() {
            return retryable;
        }
    }
}
