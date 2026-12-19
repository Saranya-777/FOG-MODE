package com.fogmode.agents;

import com.fogmode.json.MiniJson;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Real Anthropic Messages API client built with JDK 21 HttpClient.
 * Implements controlled retries, request timeout, strict JSON extraction, and error classification.
 * Never logs or leaks ANTHROPIC_API_KEY.
 */
public class AnthropicClaudeClient implements ClaudeClient {

    private final ClaudeConfig config;
    private volatile HttpClient httpClient;

    public AnthropicClaudeClient(ClaudeConfig config) {
        this.config = config;
    }

    private HttpClient client() {
        HttpClient existing = this.httpClient;
        if (existing == null) {
            existing = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(Math.min(10, config.timeoutSeconds())))
                .build();
            this.httpClient = existing;
        }
        return existing;
    }

    @Override
    public boolean isLiveConfigured() {
        return config.hasCredentials();
    }

    @Override
    public String getConfiguredModel() {
        return config.model();
    }

    @Override
    public String call(String systemPrompt, String userJsonPayload) throws ClaudeApiException {
        if (!isLiveConfigured()) {
            throw new ClaudeApiException("Anthropic API key is not configured.", false);
        }

        Map<String, Object> body = MiniJson.object();
        body.put("model", config.model());
        body.put("max_tokens", 1024);
        body.put("temperature", 0);
        body.put("system", systemPrompt);
        Map<String, Object> userMsg = MiniJson.object();
        userMsg.put("role", "user");
        userMsg.put("content", userJsonPayload);
        body.put("messages", List.of(userMsg));
        String serializedBody = MiniJson.stringify(body);

        int attempts = config.maxRetries() + 1;
        ClaudeApiException lastError = null;

        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(config.apiUrl()))
                    .timeout(Duration.ofSeconds(config.timeoutSeconds()))
                    .header("Content-Type", "application/json")
                    .header("x-api-key", config.apiKey())
                    .header("anthropic-version", config.apiVersion())
                    .POST(HttpRequest.BodyPublishers.ofString(serializedBody))
                    .build();

                HttpResponse<String> response = client().send(request, HttpResponse.BodyHandlers.ofString());
                int status = response.statusCode();
                if (status >= 200 && status < 300) {
                    return extractTextContent(response.body());
                }
                boolean retryable = status == 429 || status >= 500;
                lastError = new ClaudeApiException("Anthropic API returned HTTP " + status, retryable);
                if (!retryable || attempt == attempts) {
                    throw lastError;
                }
                sleepBackoff(attempt);
            } catch (HttpTimeoutException e) {
                lastError = new ClaudeApiException("Anthropic API request timed out after " + config.timeoutSeconds() + "s.", e, true);
                if (attempt == attempts) throw lastError;
                sleepBackoff(attempt);
            } catch (ClaudeApiException e) {
                throw e;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ClaudeApiException("Anthropic API request interrupted.", e, false);
            } catch (Exception e) {
                lastError = new ClaudeApiException("Anthropic API connection failure: " + e.getMessage(), e, true);
                if (attempt == attempts) throw lastError;
                sleepBackoff(attempt);
            }
        }
        throw lastError != null ? lastError : new ClaudeApiException("Anthropic API call failed.", false);
    }

    static String extractTextContent(String rawApiResponse) throws ClaudeApiException {
        try {
            Map<String, Object> root = MiniJson.parseObject(rawApiResponse);
            List<Object> content = MiniJson.getList(root, "content");
            if (content == null || content.isEmpty()) {
                throw new ClaudeApiException("Anthropic API response missing content array.", false);
            }
            for (Object block : content) {
                if (block instanceof Map<?, ?> map) {
                    Object type = map.get("type");
                    Object text = map.get("text");
                    if ("text".equals(type) && text != null) {
                        return stripCodeFences(String.valueOf(text).trim());
                    }
                }
            }
            throw new ClaudeApiException("Anthropic API response did not contain a text block.", false);
        } catch (ClaudeApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ClaudeApiException("Unable to parse Anthropic API response envelope.", e, false);
        }
    }

    static String stripCodeFences(String text) {
        if (text == null) return "";
        String t = text.trim();
        if (t.startsWith("```json")) {
            t = t.substring(7).trim();
        } else if (t.startsWith("```")) {
            t = t.substring(3).trim();
        }
        if (t.endsWith("```")) {
            t = t.substring(0, t.length() - 3).trim();
        }
        return t;
    }

    private void sleepBackoff(int attempt) {
        try {
            Thread.sleep(300L * attempt);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
