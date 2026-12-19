package com.fogmode.agents;

import com.fogmode.json.MiniJson;
import com.fogmode.model.Journey;
import com.fogmode.model.RiskAssessment;
import com.fogmode.model.RiskLevel;
import com.fogmode.risk.DeterministicRiskEngine;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * AGENT 2: Connection Risk Analysis Agent.
 * Explains deterministic Java risk calculation, identifies uncertainty factors,
 * and NEVER overrides availableBufferMinutes or riskLevel produced by DeterministicRiskEngine.
 */
public class ConnectionRiskAgent {

    public static final String AGENT_ID = "connection-risk";
    public static final String AGENT_NAME = "Connection Risk Analysis Agent";
    public static final String PROMPT_VERSION = "v1.0";
    public static final String ROLE = "Analyses deterministic transfer buffer, explains connection risk, and highlights data uncertainty factors.";

    private static final Set<String> VALID_RISK = Set.of("LOW", "MODERATE", "HIGH", "INDETERMINATE");
    private static final Set<String> VALID_CONFIDENCE = Set.of("HIGH", "MEDIUM", "LOW");

    private static final String SYSTEM_PROMPT = """
        You are the Connection Risk Analysis Agent inside FOG MODE.
        Review the deterministic Java risk calculation (availableBufferMinutes, riskLevel, bufferExceeded)
        and Agent 1 intelligence output. Explain the risk and identify uncertainties.
        CRITICAL RULES:
        - Deterministic Java calculation is the source of truth:
          Available Buffer = Connecting Train Departure - (First Train Estimated Arrival + Transfer Time)
        - NEVER override or contradict availableBufferMinutes or riskLevel.
        - Thresholds are project-defined demo thresholds (LOW >= 30m, MODERATE 10-29m, HIGH < 10m).
        - Return STRICTLY valid JSON only (no markdown fences) with keys:
          agent ("ConnectionRiskAnalysisAgent"), riskLevel (LOW|MODERATE|HIGH|INDETERMINATE),
          availableBufferMinutes (int|null), bufferExceeded (bool), riskScore (0-100),
          primaryReason (str), contributingFactors (str[]), uncertaintyFactors (str[]),
          explanation (str), thresholdDisclaimer (str), confidence (HIGH|MEDIUM|LOW).
        """;

    private final ClaudeClient claudeClient;

    public ConnectionRiskAgent(ClaudeClient claudeClient) {
        this.claudeClient = claudeClient;
    }

    public AgentResult analyze(Journey journey, RiskAssessment assessment, AgentResult trainIntelResult, Instant now) {
        long start = System.currentTimeMillis();
        Map<String, Object> input = buildInput(journey, assessment, trainIntelResult);
        List<String> warnings = new ArrayList<>();

        if (!claudeClient.isLiveConfigured()) {
            Map<String, Object> demoOut = runDeterministicSimulation(journey, assessment, trainIntelResult);
            warnings.add("DEMO MODE: Risk explanation generated locally because ANTHROPIC_API_KEY is not configured.");
            return new AgentResult(
                AGENT_ID, AGENT_NAME, ROLE, PROMPT_VERSION,
                AgentExecutionMode.DEMO_SIMULATED,
                "demo-rule-engine (Claude not active)",
                validateOutput(demoOut, assessment).isEmpty(),
                input, demoOut, warnings, null,
                System.currentTimeMillis() - start,
                now.toString()
            );
        }

        try {
            String raw = claudeClient.call(SYSTEM_PROMPT, MiniJson.stringify(input));
            Map<String, Object> parsed = MiniJson.parseObject(raw);
            List<String> schemaErrors = validateOutput(parsed, assessment);
            if (!schemaErrors.isEmpty()) {
                Map<String, Object> fallback = runDeterministicSimulation(journey, assessment, trainIntelResult);
                warnings.add("DEMO FALLBACK activated because Claude response violated schema or deterministic invariants.");
                return new AgentResult(
                    AGENT_ID, AGENT_NAME, ROLE, PROMPT_VERSION,
                    AgentExecutionMode.DEMO_FALLBACK_API_ERROR,
                    claudeClient.getConfiguredModel(),
                    false,
                    input, fallback, warnings, String.join("; ", schemaErrors),
                    System.currentTimeMillis() - start,
                    now.toString()
                );
            }
            return new AgentResult(
                AGENT_ID, AGENT_NAME, ROLE, PROMPT_VERSION,
                AgentExecutionMode.REAL_CLAUDE,
                claudeClient.getConfiguredModel(),
                true,
                input, parsed, warnings, null,
                System.currentTimeMillis() - start,
                now.toString()
            );
        } catch (Exception e) {
            Map<String, Object> fallback = runDeterministicSimulation(journey, assessment, trainIntelResult);
            warnings.add("DEMO FALLBACK activated because Claude API call failed.");
            return new AgentResult(
                AGENT_ID, AGENT_NAME, ROLE, PROMPT_VERSION,
                AgentExecutionMode.DEMO_FALLBACK_API_ERROR,
                claudeClient.getConfiguredModel(),
                false,
                input, fallback, warnings, e.getMessage(),
                System.currentTimeMillis() - start,
                now.toString()
            );
        }
    }

    private Map<String, Object> buildInput(Journey j, RiskAssessment ra, AgentResult intel) {
        Map<String, Object> in = MiniJson.object();
        in.put("journeyId", j.getId());
        in.put("firstTrainNumber", j.getFirstTrainNumber());
        in.put("connectingTrainNumber", j.getConnectingTrainNumber());
        in.put("connectingStation", j.getConnectingStation());
        in.put("deterministicCalculation", ra.toMap());
        in.put("trainIntelligenceOutput", intel != null ? intel.outputPayload() : null);
        return in;
    }

    private Map<String, Object> runDeterministicSimulation(Journey j, RiskAssessment ra, AgentResult intel) {
        List<String> factors = new ArrayList<>();
        if (ra.delayMinutes() != null && ra.delayMinutes() > 0) {
            factors.add("First train delay: +" + ra.delayMinutes() + " min vs scheduled arrival.");
        } else if (ra.delayMinutes() != null) {
            factors.add("First train is on or ahead of schedule (" + ra.delayMinutes() + " min).");
        }
        factors.add("Required station transfer time: " + ra.transferTimeMinutes() + " min.");
        if (ra.availableBufferMinutes() != null) {
            factors.add("Calculated buffer: " + ra.availableBufferMinutes() + " min (" + ra.riskLevel().name() + ").");
        }
        if (ra.bufferExceeded()) {
            factors.add("Estimated transfer window has been exceeded (negative buffer).");
        }

        List<String> uncertainties = new ArrayList<>(ra.uncertaintyFlags());
        if (intel != null && intel.outputPayload() != null) {
            List<Object> anomalies = MiniJson.getList(intel.outputPayload(), "anomalies");
            if (anomalies != null) {
                for (Object a : anomalies) {
                    String s = String.valueOf(a);
                    if (!uncertainties.contains(s)) uncertainties.add(s);
                }
            }
        }

        String explanation;
        if (ra.riskLevel() == RiskLevel.INDETERMINATE) {
            explanation = "Connection risk could not be determined because essential arrival or departure timing is missing or invalid. Please check official railway status before making travel decisions.";
        } else if (ra.bufferExceeded()) {
            explanation = String.format(
                "With train %s estimated at %s and a %d-minute transfer at %s, the passenger would reach the platform %d minutes after train %s departs (%s). Transfer window is exceeded.",
                j.getFirstTrainNumber(), ra.firstTrainEta(), ra.transferTimeMinutes(),
                j.getConnectingStation(), Math.abs(ra.availableBufferMinutes()),
                j.getConnectingTrainNumber(), ra.connectingTrainDeparture()
            );
        } else {
            explanation = String.format(
                "Based on deterministic calculation (%s), %d minutes remain between completing transfer at %s and train %s departing at %s. Classified as %s under project-defined demo thresholds.",
                ra.calculationFormula(), ra.availableBufferMinutes(),
                j.getConnectingStation(), j.getConnectingTrainNumber(),
                ra.connectingTrainDeparture(), ra.riskLevel().name()
            );
        }

        String confidence = (ra.stale() || ra.riskLevel() == RiskLevel.INDETERMINATE) ? "LOW"
            : (j.isSimulated() ? "MEDIUM" : "HIGH");

        Map<String, Object> out = MiniJson.object();
        out.put("agent", "ConnectionRiskAnalysisAgent");
        out.put("riskLevel", ra.riskLevel().name());
        out.put("availableBufferMinutes", ra.availableBufferMinutes());
        out.put("bufferExceeded", ra.bufferExceeded());
        out.put("riskScore", ra.riskScore());
        out.put("primaryReason", ra.primaryReason());
        out.put("contributingFactors", factors);
        out.put("uncertaintyFactors", uncertainties);
        out.put("explanation", explanation);
        out.put("thresholdDisclaimer", DeterministicRiskEngine.THRESHOLD_DISCLAIMER);
        out.put("confidence", confidence);
        return out;
    }

    public List<String> validateOutput(Map<String, Object> map, RiskAssessment expected) {
        List<String> errors = new ArrayList<>();
        if (map == null) {
            errors.add("Output payload is null");
            return errors;
        }
        String[] required = {
            "agent", "riskLevel", "bufferExceeded", "riskScore", "primaryReason",
            "contributingFactors", "uncertaintyFactors", "explanation", "thresholdDisclaimer", "confidence"
        };
        for (String k : required) {
            if (!map.containsKey(k)) errors.add("Missing required key: " + k);
        }
        if (!"ConnectionRiskAnalysisAgent".equals(MiniJson.getString(map, "agent"))) {
            errors.add("agent must equal ConnectionRiskAnalysisAgent");
        }
        String rl = MiniJson.getString(map, "riskLevel");
        if (rl == null || !VALID_RISK.contains(rl)) {
            errors.add("Invalid riskLevel: " + rl);
        } else if (expected != null && !expected.riskLevel().name().equals(rl)) {
            errors.add("AI agent riskLevel (" + rl + ") contradicts deterministic Java riskLevel (" + expected.riskLevel().name() + ")");
        }
        if (expected != null && map.containsKey("availableBufferMinutes")) {
            Integer returnedBuffer = MiniJson.getInt(map, "availableBufferMinutes");
            if (!Objects.equals(expected.availableBufferMinutes(), returnedBuffer)) {
                errors.add("AI agent availableBufferMinutes (" + returnedBuffer + ") contradicts deterministic value (" + expected.availableBufferMinutes() + ")");
            }
        }
        Integer score = MiniJson.getInt(map, "riskScore");
        if (score == null || score < 0 || score > 100) {
            errors.add("riskScore must be integer 0–100");
        }
        String conf = MiniJson.getString(map, "confidence");
        if (conf == null || !VALID_CONFIDENCE.contains(conf)) {
            errors.add("Invalid confidence: " + conf);
        }
        return errors;
    }
}
