package com.fogmode.agents;

import com.fogmode.json.MiniJson;
import com.fogmode.model.Journey;
import com.fogmode.model.RiskAssessment;
import com.fogmode.model.RiskLevel;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * AGENT 3: Passenger Journey Assistant.
 * Converts technical risk findings into calm, actionable passenger guidance.
 * NEVER guarantees a connection and NEVER invents alternative train schedules/availability.
 */
public class PassengerAssistantAgent {

    public static final String AGENT_ID = "passenger-assistant";
    public static final String AGENT_NAME = "Passenger Journey Assistant";
    public static final String PROMPT_VERSION = "v1.0";
    public static final String ROLE = "Explains connection risk in simple language and provides calm, practical next steps without guaranteeing connections.";

    private static final Set<String> VALID_URGENCY = Set.of("CALM", "ATTENTIVE", "URGENT", "VERIFY_FIRST");
    private static final String DEFAULT_DISCLAIMER =
        "Connection cannot be guaranteed. Always verify live platform displays and official railway announcements.";

    private static final String SYSTEM_PROMPT = """
        You are the Passenger Journey Assistant inside FOG MODE.
        Translate the connection risk analysis into simple, empathetic, practical guidance.
        STRICT RULES:
        - NEVER guarantee that a passenger will catch or miss a connection.
        - Suggest alternative trains ONLY if explicitly listed in verifiedAlternatives input. Otherwise advise checking official railway enquiry channels.
        - Never invent platform numbers, train numbers, or ticket availability.
        - Return STRICTLY valid JSON only (no markdown fences) with keys:
          agent ("PassengerJourneyAssistant"), headline (str), plainLanguageSummary (str),
          recommendedNextSteps (str[]), alternativeOptionsNote (str), verifiedAlternativesUsed (bool),
          freshnessNotice (str), guaranteeDisclaimer (str), urgencyLevel (CALM|ATTENTIVE|URGENT|VERIFY_FIRST).
        """;

    private final ClaudeClient claudeClient;

    public PassengerAssistantAgent(ClaudeClient claudeClient) {
        this.claudeClient = claudeClient;
    }

    public AgentResult analyze(
        Journey journey,
        RiskAssessment assessment,
        AgentResult riskAnalysisResult,
        List<Map<String, Object>> verifiedAlternatives,
        Instant now
    ) {
        long start = System.currentTimeMillis();
        List<Map<String, Object>> safeAlternatives = verifiedAlternatives == null ? List.of() : verifiedAlternatives;
        Map<String, Object> input = buildInput(journey, assessment, riskAnalysisResult, safeAlternatives);
        List<String> warnings = new ArrayList<>();

        if (!claudeClient.isLiveConfigured()) {
            Map<String, Object> demoOut = runDeterministicSimulation(journey, assessment, safeAlternatives);
            warnings.add("DEMO MODE: Passenger guidance generated locally because ANTHROPIC_API_KEY is not configured.");
            return new AgentResult(
                AGENT_ID, AGENT_NAME, ROLE, PROMPT_VERSION,
                AgentExecutionMode.DEMO_SIMULATED,
                "demo-rule-engine (Claude not active)",
                validateOutput(demoOut, !safeAlternatives.isEmpty()).isEmpty(),
                input, demoOut, warnings, null,
                System.currentTimeMillis() - start,
                now.toString()
            );
        }

        try {
            String raw = claudeClient.call(SYSTEM_PROMPT, MiniJson.stringify(input));
            Map<String, Object> parsed = MiniJson.parseObject(raw);
            List<String> schemaErrors = validateOutput(parsed, !safeAlternatives.isEmpty());
            if (!schemaErrors.isEmpty()) {
                Map<String, Object> fallback = runDeterministicSimulation(journey, assessment, safeAlternatives);
                warnings.add("DEMO FALLBACK activated because Claude response violated safety or schema rules.");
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
            Map<String, Object> fallback = runDeterministicSimulation(journey, assessment, safeAlternatives);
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

    private Map<String, Object> buildInput(
        Journey j,
        RiskAssessment ra,
        AgentResult riskResult,
        List<Map<String, Object>> verifiedAlternatives
    ) {
        Map<String, Object> in = MiniJson.object();
        in.put("firstTrainNumber", j.getFirstTrainNumber());
        in.put("connectingTrainNumber", j.getConnectingTrainNumber());
        in.put("connectingStation", j.getConnectingStation());
        in.put("riskAssessment", ra.toMap());
        in.put("riskAgentOutput", riskResult != null ? riskResult.outputPayload() : null);
        in.put("verifiedAlternatives", verifiedAlternatives);
        in.put("simulatedData", j.isSimulated());
        return in;
    }

    private Map<String, Object> runDeterministicSimulation(
        Journey j,
        RiskAssessment ra,
        List<Map<String, Object>> verifiedAlternatives
    ) {
        String headline;
        String summary;
        String urgency;
        List<String> steps = new ArrayList<>();

        if (ra.riskLevel() == RiskLevel.INDETERMINATE) {
            urgency = "VERIFY_FIRST";
            headline = "More timing information needed";
            summary = "We do not have complete arrival or departure data to estimate your buffer at " + j.getConnectingStation() + ".";
            steps.add("Check the latest arrival estimate for train " + j.getFirstTrainNumber() + " on an official railway enquiry service.");
            steps.add("Confirm departure time and platform for train " + j.getConnectingTrainNumber() + " before changing tickets.");
            steps.add("Re-run FOG MODE analysis once updated timings are available.");
        } else if (ra.bufferExceeded()) {
            urgency = "URGENT";
            headline = "Estimated transfer window exceeded";
            summary = "Based on current timings, you would arrive approximately " + Math.abs(ra.availableBufferMinutes())
                + " minutes after train " + j.getConnectingTrainNumber() + " is scheduled to depart " + j.getConnectingStation() + ".";
            steps.add("Prepare a backup plan early rather than rushing between platforms with luggage.");
            steps.add("Check official railway enquiry channels or the station help desk for verified later trains and seat availability.");
            steps.add("Ask onboard or station staff about missed-connection assistance if both segments are on a linked booking.");
            steps.add("Keep checking train " + j.getConnectingTrainNumber() + " status in case it is also delayed by fog.");
        } else if (ra.riskLevel() == RiskLevel.HIGH) {
            urgency = "URGENT";
            headline = "Very tight connection — stay alert";
            summary = "Only " + ra.availableBufferMinutes() + " minutes remain after allowing " + ra.transferTimeMinutes()
                + " minutes to transfer at " + j.getConnectingStation() + ". Any small extra delay could eat up this cushion.";
            steps.add("Pack bags and move near the coach exit before arriving at " + j.getConnectingStation() + ".");
            steps.add("Confirm the exact platform for train " + j.getConnectingTrainNumber() + " as soon as you step onto the station.");
            steps.add("Avoid long detour queues on footbridges; prioritize direct authorised exits or lifts if needed.");
            steps.add("Have a contingency plan ready via official enquiry channels in case the first train slips further.");
        } else if (ra.riskLevel() == RiskLevel.MODERATE) {
            urgency = "ATTENTIVE";
            headline = "Moderate connection cushion — keep monitoring";
            summary = "You currently have an estimated " + ra.availableBufferMinutes() + "-minute buffer after transfer time at "
                + j.getConnectingStation() + ". That is workable in normal conditions, though fog delays can shift quickly.";
            steps.add("Monitor train " + j.getFirstTrainNumber() + " updates every 10–15 minutes while approaching " + j.getConnectingStation() + ".");
            steps.add("Check the connecting platform early so you can walk straight there upon arrival.");
            steps.add("Keep essentials easily accessible in case the buffer narrows below 10 minutes.");
        } else {
            urgency = "CALM";
            headline = "Comfortable buffer estimated right now";
            summary = "Right now, you have roughly " + ra.availableBufferMinutes() + " minutes of extra buffer beyond the "
                + ra.transferTimeMinutes() + "-minute transfer time at " + j.getConnectingStation() + ".";
            steps.add("Continue periodic checks for fog updates as you get closer to " + j.getConnectingStation() + ".");
            steps.add("Verify the departure platform on station display boards when you arrive.");
            steps.add("Enjoy a calm transfer, keeping your ticket and ID handy.");
        }

        boolean hasVerified = !verifiedAlternatives.isEmpty();
        String altNote = hasVerified
            ? "Verified alternative options were supplied with the request and can be reviewed with the passenger."
            : "No verified alternative train schedule or live seat availability was provided, so FOG MODE intentionally does not suggest specific alternate trains. Check official railway enquiry channels before rebooking.";

        String freshnessNotice;
        if (ra.stale()) {
            freshnessNotice = "Warning: Underlying train data is stale (" + ra.dataAgeMinutes() + " min old). Treat this guidance with extra caution and refresh timings.";
        } else if (j.isSimulated()) {
            freshnessNotice = "Demo notice: Guidance is based on simulated sample data, not a live railway status feed.";
        } else {
            freshnessNotice = "Data appears fresh (" + (ra.dataAgeMinutes() == null ? "recent" : ra.dataAgeMinutes() + " min old") + ").";
        }

        Map<String, Object> out = MiniJson.object();
        out.put("agent", "PassengerJourneyAssistant");
        out.put("headline", headline);
        out.put("plainLanguageSummary", summary);
        out.put("recommendedNextSteps", steps);
        out.put("alternativeOptionsNote", altNote);
        out.put("verifiedAlternativesUsed", hasVerified);
        out.put("freshnessNotice", freshnessNotice);
        out.put("guaranteeDisclaimer", DEFAULT_DISCLAIMER);
        out.put("urgencyLevel", urgency);
        return out;
    }

    public List<String> validateOutput(Map<String, Object> map, boolean verifiedAlternativesProvided) {
        List<String> errors = new ArrayList<>();
        if (map == null) {
            errors.add("Output payload is null");
            return errors;
        }
        String[] required = {
            "agent", "headline", "plainLanguageSummary", "recommendedNextSteps",
            "alternativeOptionsNote", "verifiedAlternativesUsed", "freshnessNotice",
            "guaranteeDisclaimer", "urgencyLevel"
        };
        for (String k : required) {
            if (!map.containsKey(k)) errors.add("Missing required key: " + k);
        }
        if (!"PassengerJourneyAssistant".equals(MiniJson.getString(map, "agent"))) {
            errors.add("agent must equal PassengerJourneyAssistant");
        }
        Boolean usedAlt = MiniJson.getBoolean(map, "verifiedAlternativesUsed");
        if (Boolean.TRUE.equals(usedAlt) && !verifiedAlternativesProvided) {
            errors.add("verifiedAlternativesUsed cannot be true when no verified alternatives were supplied");
        }
        String urgency = MiniJson.getString(map, "urgencyLevel");
        if (urgency == null || !VALID_URGENCY.contains(urgency)) {
            errors.add("Invalid urgencyLevel: " + urgency);
        }
        List<Object> steps = MiniJson.getList(map, "recommendedNextSteps");
        if (steps == null || steps.isEmpty()) {
            errors.add("recommendedNextSteps must be a non-empty array");
        }
        return errors;
    }
}
