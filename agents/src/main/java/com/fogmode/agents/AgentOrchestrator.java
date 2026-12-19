package com.fogmode.agents;

import com.fogmode.json.MiniJson;
import com.fogmode.model.Journey;
import com.fogmode.model.RiskAssessment;
import com.fogmode.model.TrainStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * Coordinates FOG MODE's three independent Claude-powered AI agents in a deterministic pipeline:
 *   1. TrainIntelligenceAgent
 *   2. ConnectionRiskAgent (anchored to Java DeterministicRiskEngine)
 *   3. PassengerAssistantAgent (plain-language guidance, no connection guarantees)
 */
public class AgentOrchestrator {

    private final TrainIntelligenceAgent trainIntelligenceAgent;
    private final ConnectionRiskAgent connectionRiskAgent;
    private final PassengerAssistantAgent passengerAssistantAgent;
    private final ClaudeClient claudeClient;

    public AgentOrchestrator(
        TrainIntelligenceAgent trainIntelligenceAgent,
        ConnectionRiskAgent connectionRiskAgent,
        PassengerAssistantAgent passengerAssistantAgent,
        ClaudeClient claudeClient
    ) {
        this.trainIntelligenceAgent = trainIntelligenceAgent;
        this.connectionRiskAgent = connectionRiskAgent;
        this.passengerAssistantAgent = passengerAssistantAgent;
        this.claudeClient = claudeClient;
    }

    public AnalysisBundle runAll(
        Journey journey,
        TrainStatus trainStatus,
        RiskAssessment riskAssessment,
        List<Map<String, Object>> verifiedAlternatives,
        Instant now
    ) {
        AgentResult agent1 = trainIntelligenceAgent.analyze(journey, trainStatus, now);
        AgentResult agent2 = connectionRiskAgent.analyze(journey, riskAssessment, agent1, now);
        AgentResult agent3 = passengerAssistantAgent.analyze(journey, riskAssessment, agent2, verifiedAlternatives, now);

        boolean anySimulated = agent1.executionMode().isSimulated()
            || agent2.executionMode().isSimulated()
            || agent3.executionMode().isSimulated();

        String overallMode;
        if (!anySimulated) {
            overallMode = "REAL_CLAUDE";
        } else if (agent1.executionMode() == AgentExecutionMode.DEMO_FALLBACK_API_ERROR
            || agent2.executionMode() == AgentExecutionMode.DEMO_FALLBACK_API_ERROR
            || agent3.executionMode() == AgentExecutionMode.DEMO_FALLBACK_API_ERROR) {
            overallMode = "DEMO_FALLBACK_API_ERROR";
        } else {
            overallMode = "DEMO_SIMULATED";
        }

        return new AnalysisBundle(agent1, agent2, agent3, overallMode, anySimulated, claudeClient.getConfiguredModel(), now.toString());
    }

    public List<Map<String, Object>> describeAgents() {
        boolean live = claudeClient.isLiveConfigured();
        String mode = live ? AgentExecutionMode.REAL_CLAUDE.name() : AgentExecutionMode.DEMO_SIMULATED.name();
        String modeLabel = live ? AgentExecutionMode.REAL_CLAUDE.getLabel() : AgentExecutionMode.DEMO_SIMULATED.getLabel();
        String model = live ? claudeClient.getConfiguredModel() : "demo-rule-engine (ANTHROPIC_API_KEY not set)";

        Map<String, Object> a1 = MiniJson.object();
        a1.put("agentId", TrainIntelligenceAgent.AGENT_ID);
        a1.put("agentName", TrainIntelligenceAgent.AGENT_NAME);
        a1.put("role", TrainIntelligenceAgent.ROLE);
        a1.put("promptVersion", TrainIntelligenceAgent.PROMPT_VERSION);
        a1.put("executionMode", mode);
        a1.put("executionModeLabel", modeLabel);
        a1.put("simulated", !live);
        a1.put("model", model);
        a1.put("schemaPath", "agents/train-intelligence/schema.json");

        Map<String, Object> a2 = MiniJson.object();
        a2.put("agentId", ConnectionRiskAgent.AGENT_ID);
        a2.put("agentName", ConnectionRiskAgent.AGENT_NAME);
        a2.put("role", ConnectionRiskAgent.ROLE);
        a2.put("promptVersion", ConnectionRiskAgent.PROMPT_VERSION);
        a2.put("executionMode", mode);
        a2.put("executionModeLabel", modeLabel);
        a2.put("simulated", !live);
        a2.put("model", model);
        a2.put("schemaPath", "agents/connection-risk/schema.json");

        Map<String, Object> a3 = MiniJson.object();
        a3.put("agentId", PassengerAssistantAgent.AGENT_ID);
        a3.put("agentName", PassengerAssistantAgent.AGENT_NAME);
        a3.put("role", PassengerAssistantAgent.ROLE);
        a3.put("promptVersion", PassengerAssistantAgent.PROMPT_VERSION);
        a3.put("executionMode", mode);
        a3.put("executionModeLabel", modeLabel);
        a3.put("simulated", !live);
        a3.put("model", model);
        a3.put("schemaPath", "agents/passenger-assistant/schema.json");

        return List.of(a1, a2, a3);
    }

    public record AnalysisBundle(
        AgentResult trainIntelligence,
        AgentResult connectionRisk,
        AgentResult passengerAssistant,
        String overallMode,
        boolean simulated,
        String configuredModel,
        String analyzedAt
    ) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = MiniJson.object();
            m.put("overallMode", overallMode);
            m.put("overallModeLabel", "REAL_CLAUDE".equals(overallMode) ? "Real Claude AI"
                : ("DEMO_FALLBACK_API_ERROR".equals(overallMode) ? "Demo Fallback (Claude Unavailable/Invalid)" : "Demo Mode (Simulated)"));
            m.put("simulated", simulated);
            m.put("configuredModel", configuredModel);
            m.put("analyzedAt", analyzedAt);
            m.put("trainIntelligence", trainIntelligence.toMap());
            m.put("connectionRisk", connectionRisk.toMap());
            m.put("passengerAssistant", passengerAssistant.toMap());
            return m;
        }
    }
}
