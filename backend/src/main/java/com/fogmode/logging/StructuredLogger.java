package com.fogmode.logging;

import com.fogmode.json.MiniJson;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * Structured JSON logger compatible with Amazon CloudWatch Logs.
 * Automatically redacts sensitive fields (API keys, secrets, passwords, tokens).
 */
public final class StructuredLogger {

    private static final Set<String> SENSITIVE_KEYS = Set.of(
        "authorization", "apikey", "api_key", "anthropic_api_key",
        "password", "passwordhash", "secret", "token", "access_token", "id_token"
    );

    private final String component;
    private final boolean muted;

    public StructuredLogger(String component) {
        this(component, false);
    }

    public StructuredLogger(String component, boolean muted) {
        this.component = component;
        this.muted = muted;
    }

    public void info(String event, Map<String, Object> fields) {
        log("INFO", event, fields);
    }

    public void warn(String event, Map<String, Object> fields) {
        log("WARN", event, fields);
    }

    public void error(String event, Map<String, Object> fields) {
        log("ERROR", event, fields);
    }

    private void log(String level, String event, Map<String, Object> fields) {
        if (muted) return;
        Map<String, Object> entry = MiniJson.object();
        entry.put("timestamp", Instant.now().toString());
        entry.put("level", level);
        entry.put("component", component);
        entry.put("event", event);
        if (fields != null) {
            Map<String, Object> safe = MiniJson.object();
            for (Map.Entry<String, Object> e : fields.entrySet()) {
                String k = e.getKey();
                if (k != null && SENSITIVE_KEYS.contains(k.toLowerCase())) {
                    safe.put(k, "[REDACTED]");
                } else {
                    safe.put(k, e.getValue());
                }
            }
            entry.put("fields", safe);
        }
        String line = MiniJson.stringify(entry);
        if ("ERROR".equals(level)) {
            System.err.println(line);
        } else {
            System.out.println(line);
        }
    }
}
