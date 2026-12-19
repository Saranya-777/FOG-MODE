package com.fogmode.agents;

/**
 * Execution transparency enum for FOG MODE's three Claude AI agents.
 * Never claims REAL_CLAUDE when demo simulation or fallback is active.
 */
public enum AgentExecutionMode {
    REAL_CLAUDE("Real Claude AI"),
    DEMO_SIMULATED("Demo Mode (Simulated)"),
    DEMO_FALLBACK_API_ERROR("Demo Fallback (Claude Unavailable/Invalid)");

    private final String label;

    AgentExecutionMode(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    public boolean isSimulated() {
        return this != REAL_CLAUDE;
    }
}
