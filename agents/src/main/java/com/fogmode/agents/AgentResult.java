package com.fogmode.agents;

import com.fogmode.json.MiniJson;
import java.util.List;
import java.util.Map;

/**
 * Standardized structured output envelope returned by each FOG MODE AI agent.
 */
public record AgentResult(
    String agentId,
    String agentName,
    String role,
    String promptVersion,
    AgentExecutionMode executionMode,
    String model,
    boolean valid,
    Map<String, Object> inputPayload,
    Map<String, Object> outputPayload,
    List<String> warnings,
    String error,
    long latencyMs,
    String executedAt
) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = MiniJson.object();
        m.put("agentId", agentId);
        m.put("agentName", agentName);
        m.put("role", role);
        m.put("promptVersion", promptVersion);
        m.put("executionMode", executionMode.name());
        m.put("executionModeLabel", executionMode.getLabel());
        m.put("simulated", executionMode.isSimulated());
        m.put("model", model);
        m.put("valid", valid);
        m.put("input", inputPayload);
        m.put("output", outputPayload);
        m.put("warnings", warnings);
        m.put("error", error);
        m.put("latencyMs", latencyMs);
        m.put("executedAt", executedAt);
        return m;
    }
}
