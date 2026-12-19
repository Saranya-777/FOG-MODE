package com.fogmode.agents;

import com.fogmode.json.MiniJson;
import com.fogmode.model.Journey;
import com.fogmode.model.TrainStatus;
import com.fogmode.provider.TrainDataValidator;
import com.fogmode.risk.DeterministicRiskEngine;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AGENT 1: Train Intelligence Agent.
 * Analyses incoming train-running info, validates train numbers/stations, detects delays,
 * verifies ETA consistency, flags stale/incomplete info, and NEVER invents missing data.
 */
public class TrainIntelligenceAgent {

    public static final String AGENT_ID = "train-intelligence";
    public static final String AGENT_NAME = "Train Intelligence Agent";
    public static final String PROMPT_VERSION = "v1.0";
    public static final String ROLE = "Validates train & station data, identifies delays, verifies ETA consistency, and detects stale or incomplete information.";

    private static final Set<String> VALID_DELAY_STATUS = Set.of("ON_TIME", "MINOR_DELAY", "MAJOR_DELAY", "UNKNOWN");
    private static final Set<String> VALID_QUALITY = Set.of("COMPLETE", "PARTIAL", "STALE", "INVALID");
    private static final Set<String> VALID_CONFIDENCE = Set.of("HIGH", "MEDIUM", "LOW");

    private static final String SYSTEM_PROMPT = """
        You are the Train Intelligence Agent inside FOG MODE, a Smart Train Connection Risk Alert System.
        Analyse the incoming train JSON payload. Validate train numbers and station info, detect delay minutes,
        verify estimated arrival consistency, and flag stale or incomplete fields.
        STRICT RULES:
        - NEVER invent missing train names, platforms, delays, or ETAs.
        - Preserve declared dataSource (never claim simulated data is live).
        - Return STRICTLY valid JSON only (no markdown fences, no prose outside JSON) with keys:
          agent ("TrainIntelligenceAgent"), validTrainNumbers (bool), firstTrainNumber (str),
          connectingTrainNumber (str), stationValid (bool), delayMinutes (int|null),
          delayStatus (ON_TIME|MINOR_DELAY|MAJOR_DELAY|UNKNOWN), estimatedArrivalVerified (bool),
          dataQuality (COMPLETE|PARTIAL|STALE|INVALID), isStale (bool), missingFields (str[]),
          anomalies (str[]), summary (str), confidence (HIGH|MEDIUM|LOW).
        """;

    private final ClaudeClient claudeClient;
    private final TrainDataValidator validator;

    public TrainIntelligenceAgent(ClaudeClient claudeClient, TrainDataValidator validator) {
        this.claudeClient = claudeClient;
        this.validator = validator;
    }

    public AgentResult analyze(Journey journey, TrainStatus trainStatus, Instant now) {
        long start = System.currentTimeMillis();
        Map<String, Object> input = buildInput(journey, trainStatus, now);
        List<String> warnings = new ArrayList<>();

        if (!claudeClient.isLiveConfigured()) {
            Map<String, Object> demoOut = runDeterministicSimulation(journey, trainStatus, now);
            warnings.add("DEMO MODE: Simulated locally because ANTHROPIC_API_KEY is not configured.");
            return new AgentResult(
                AGENT_ID, AGENT_NAME, ROLE, PROMPT_VERSION,
                AgentExecutionMode.DEMO_SIMULATED,
                "demo-rule-engine (Claude not active)",
                validateOutput(demoOut).isEmpty(),
                input, demoOut, warnings, null,
                System.currentTimeMillis() - start,
                now.toString()
            );
        }

        try {
            String raw = claudeClient.call(SYSTEM_PROMPT, MiniJson.stringify(input));
            Map<String, Object> parsed = MiniJson.parseObject(raw);
            List<String> schemaErrors = validateOutput(parsed);
            if (!schemaErrors.isEmpty()) {
                Map<String, Object> fallback = runDeterministicSimulation(journey, trainStatus, now);
                String errMsg = "Invalid Claude response schema: " + String.join("; ", schemaErrors);
                warnings.add("DEMO FALLBACK activated because Claude returned an invalid JSON payload.");
                return new AgentResult(
                    AGENT_ID, AGENT_NAME, ROLE, PROMPT_VERSION,
                    AgentExecutionMode.DEMO_FALLBACK_API_ERROR,
                    claudeClient.getConfiguredModel(),
                    false,
                    input, fallback, warnings, errMsg,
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
            Map<String, Object> fallback = runDeterministicSimulation(journey, trainStatus, now);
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

    private Map<String, Object> buildInput(Journey j, TrainStatus ts, Instant now) {
        Map<String, Object> in = MiniJson.object();
        in.put("firstTrainNumber", j.getFirstTrainNumber());
        in.put("firstTrainName", j.getFirstTrainName());
        in.put("connectingTrainNumber", j.getConnectingTrainNumber());
        in.put("connectingStation", j.getConnectingStation());
        in.put("scheduledArrival", j.getFirstTrainScheduledArrival());
        in.put("estimatedArrival", j.getFirstTrainEstimatedArrival());
        in.put("connectingDeparture", j.getConnectingTrainDeparture());
        in.put("dataSource", j.getDataSource());
        in.put("simulated", j.isSimulated());
        in.put("lastUpdated", j.getLastDataUpdated());
        in.put("staleThresholdMinutes", validator.getStaleThresholdMinutes());
        in.put("evaluationTime", now.toString());
        if (ts != null) {
            in.put("providerAgeMinutes", ts.dataAgeMinutes());
            in.put("providerStaleFlag", ts.stale());
        }
        return in;
    }

    private Map<String, Object> runDeterministicSimulation(Journey j, TrainStatus ts, Instant now) {
        boolean firstValid = validator.isValidTrainNumber(j.getFirstTrainNumber());
        boolean secondValid = validator.isValidTrainNumber(j.getConnectingTrainNumber());
        boolean validNums = firstValid && secondValid;
        boolean stationValid = validator.isValidStation(j.getConnectingStation());

        List<String> missing = new ArrayList<>();
        List<String> anomalies = new ArrayList<>();

        if (isBlank(j.getFirstTrainScheduledArrival())) missing.add("firstTrainScheduledArrival");
        if (isBlank(j.getFirstTrainEstimatedArrival())) missing.add("firstTrainEstimatedArrival");
        if (isBlank(j.getConnectingTrainDeparture())) missing.add("connectingTrainDeparture");
        if (isBlank(j.getConnectingStation())) missing.add("connectingStation");
        if (isBlank(j.getLastDataUpdated())) missing.add("lastDataUpdated");

        if (!firstValid) anomalies.add("First train number format is invalid.");
        if (!secondValid) anomalies.add("Connecting train number format is invalid.");
        if (!stationValid) anomalies.add("Connecting station value is invalid.");
        if (j.isSimulated()) anomalies.add("Using simulated demo data; live railway API is not connected.");

        TrainDataValidator.FreshnessCheck freshness = validator.checkFreshness(j.getLastDataUpdated(), now);
        if (freshness.stale()) {
            anomalies.add(freshness.message());
        }

        Integer delay = DeterministicRiskEngine.calculateDelayMinutes(
            j.getFirstTrainScheduledArrival(),
            j.getFirstTrainEstimatedArrival()
        );
        String delayStatus = "UNKNOWN";
        if (delay != null) {
            if (delay <= 5) delayStatus = "ON_TIME";
            else if (delay <= 30) delayStatus = "MINOR_DELAY";
            else delayStatus = "MAJOR_DELAY";
            if (delay < 0) anomalies.add("Estimated arrival is earlier than scheduled arrival (" + delay + " min).");
        } else if (!isBlank(j.getFirstTrainScheduledArrival()) && isBlank(j.getFirstTrainEstimatedArrival())) {
            anomalies.add("Delay cannot be calculated because estimated arrival is missing.");
        }

        boolean etaVerified = !isBlank(j.getFirstTrainEstimatedArrival())
            && TrainDataValidator.isSupportedTimeFormat(j.getFirstTrainEstimatedArrival())
            && !freshness.stale();

        String dataQuality;
        String confidence;
        if (!validNums || !stationValid) {
            dataQuality = "INVALID";
            confidence = "LOW";
        } else if (freshness.stale()) {
            dataQuality = "STALE";
            confidence = "LOW";
        } else if (!missing.isEmpty()) {
            dataQuality = "PARTIAL";
            confidence = "LOW";
        } else {
            dataQuality = "COMPLETE";
            confidence = j.isSimulated() ? "MEDIUM" : "HIGH";
        }

        String summary;
        if (dataQuality.equals("INVALID")) {
            summary = "Train or station details failed validation. Verify inputs before assessing connection risk.";
        } else if (isBlank(j.getFirstTrainEstimatedArrival())) {
            summary = "First train " + safe(j.getFirstTrainNumber()) + " is missing an estimated arrival time; no value was invented.";
        } else if (delay == null) {
            summary = "Train " + safe(j.getFirstTrainNumber()) + " has ETA " + j.getFirstTrainEstimatedArrival() + ", but scheduled arrival is missing so delay is unknown.";
        } else if (delay > 5) {
            summary = "Train " + safe(j.getFirstTrainNumber()) + " is running " + delay + " minutes behind schedule toward " + safe(j.getConnectingStation()) + (freshness.stale() ? " (warning: stale update)." : ".");
        } else {
            summary = "Train " + safe(j.getFirstTrainNumber()) + " appears near schedule (delay: " + delay + " min) at " + safe(j.getConnectingStation()) + ".";
        }

        Map<String, Object> out = MiniJson.object();
        out.put("agent", "TrainIntelligenceAgent");
        out.put("validTrainNumbers", validNums);
        out.put("firstTrainNumber", safe(j.getFirstTrainNumber()));
        out.put("connectingTrainNumber", safe(j.getConnectingTrainNumber()));
        out.put("stationValid", stationValid);
        out.put("delayMinutes", delay);
        out.put("delayStatus", delayStatus);
        out.put("estimatedArrivalVerified", etaVerified);
        out.put("dataQuality", dataQuality);
        out.put("isStale", freshness.stale());
        out.put("missingFields", missing);
        out.put("anomalies", anomalies);
        out.put("summary", summary);
        out.put("confidence", confidence);
        return out;
    }

    public List<String> validateOutput(Map<String, Object> map) {
        List<String> errors = new ArrayList<>();
        if (map == null) {
            errors.add("Output payload is null");
            return errors;
        }
        String[] required = {
            "agent", "validTrainNumbers", "firstTrainNumber", "connectingTrainNumber",
            "stationValid", "delayStatus", "estimatedArrivalVerified", "dataQuality",
            "isStale", "missingFields", "anomalies", "summary", "confidence"
        };
        for (String key : required) {
            if (!map.containsKey(key)) errors.add("Missing required key: " + key);
        }
        if (!"TrainIntelligenceAgent".equals(MiniJson.getString(map, "agent"))) {
            errors.add("agent must equal TrainIntelligenceAgent");
        }
        String delayStatus = MiniJson.getString(map, "delayStatus");
        if (delayStatus != null && !VALID_DELAY_STATUS.contains(delayStatus)) {
            errors.add("Invalid delayStatus: " + delayStatus);
        }
        String dq = MiniJson.getString(map, "dataQuality");
        if (dq != null && !VALID_QUALITY.contains(dq)) {
            errors.add("Invalid dataQuality: " + dq);
        }
        String conf = MiniJson.getString(map, "confidence");
        if (conf != null && !VALID_CONFIDENCE.contains(conf)) {
            errors.add("Invalid confidence: " + conf);
        }
        if (!(map.get("missingFields") instanceof List<?>)) {
            errors.add("missingFields must be an array");
        }
        if (!(map.get("anomalies") instanceof List<?>)) {
            errors.add("anomalies must be an array");
        }
        if (isBlank(MiniJson.getString(map, "summary"))) {
            errors.add("summary must be non-empty");
        }
        return errors;
    }

    private static boolean isBlank(String s) { return s == null || s.isBlank(); }
    private static String safe(String s) { return s == null ? "" : s.trim(); }
}
