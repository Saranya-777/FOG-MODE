package com.fogmode.model;

import com.fogmode.json.MiniJson;
import java.util.Map;

/**
 * Connection alert persisted to DynamoDB (or local single-table store).
 */
public record AlertRecord(
    String id,
    String journeyId,
    String userId,
    String severity,
    String title,
    String message,
    String source,
    boolean acknowledged,
    String createdAt
) {
    public AlertRecord withAcknowledged(boolean ack) {
        return new AlertRecord(id, journeyId, userId, severity, title, message, source, ack, createdAt);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = MiniJson.object();
        m.put("id", id);
        m.put("journeyId", journeyId);
        m.put("userId", userId);
        m.put("severity", severity);
        m.put("title", title);
        m.put("message", message);
        m.put("source", source);
        m.put("acknowledged", acknowledged);
        m.put("createdAt", createdAt);
        return m;
    }

    public static AlertRecord fromMap(Map<String, Object> m) {
        return new AlertRecord(
            MiniJson.getString(m, "id"),
            MiniJson.getString(m, "journeyId"),
            MiniJson.getString(m, "userId"),
            MiniJson.getString(m, "severity"),
            MiniJson.getString(m, "title"),
            MiniJson.getString(m, "message"),
            MiniJson.getString(m, "source"),
            Boolean.TRUE.equals(MiniJson.getBoolean(m, "acknowledged")),
            MiniJson.getString(m, "createdAt")
        );
    }
}
