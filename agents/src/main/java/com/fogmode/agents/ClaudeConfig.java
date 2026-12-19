package com.fogmode.agents;

/**
 * Runtime configuration for Anthropic Claude API access.
 * API keys are read from environment variables and NEVER exposed to the frontend or logs.
 */
public record ClaudeConfig(
    String apiKey,
    String model,
    String apiUrl,
    String apiVersion,
    int timeoutSeconds,
    int maxRetries,
    boolean forceDemo
) {
    public static ClaudeConfig fromEnv() {
        String key = envOrDefault("ANTHROPIC_API_KEY", "");
        String model = envOrDefault("ANTHROPIC_MODEL", "claude-3-5-sonnet-latest");
        String url = envOrDefault("ANTHROPIC_API_URL", "https://api.anthropic.com/v1/messages");
        String version = envOrDefault("ANTHROPIC_API_VERSION", "2023-06-01");
        int timeout = parseInt(envOrDefault("ANTHROPIC_TIMEOUT_SECONDS", "15"), 15);
        int retries = parseInt(envOrDefault("ANTHROPIC_MAX_RETRIES", "1"), 1);
        boolean forceDemo = "true".equalsIgnoreCase(envOrDefault("FOG_MODE_FORCE_DEMO_AI", "false"));
        return new ClaudeConfig(key, model, url, version, Math.max(2, timeout), Math.max(0, Math.min(3, retries)), forceDemo);
    }

    public boolean hasCredentials() {
        return !forceDemo && apiKey != null && !apiKey.isBlank();
    }

    private static String envOrDefault(String name, String def) {
        String val = System.getenv(name);
        return (val == null || val.isBlank()) ? def : val.trim();
    }

    private static int parseInt(String val, int def) {
        try {
            return Integer.parseInt(val.trim());
        } catch (Exception ignored) {
            return def;
        }
    }
}
