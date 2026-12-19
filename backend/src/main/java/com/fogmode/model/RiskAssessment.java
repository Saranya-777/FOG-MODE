package com.fogmode.model;

import com.fogmode.json.MiniJson;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Deterministic connection risk calculation output.
 * Always computed in Java before invoking AI agents.
 */
public record RiskAssessment(
    String journeyId,
    RiskLevel riskLevel,
    Integer availableBufferMinutes,
    boolean bufferExceeded,
    int riskScore,
    Integer delayMinutes,
    Integer transferTimeMinutes,
    String firstTrainEta,
    String connectingTrainDeparture,
    String calculationFormula,
    String primaryReason,
    List<String> uncertaintyFlags,
    String thresholdDisclaimer,
    String freshnessStatus,
    Long dataAgeMinutes,
    boolean stale,
    String assessedAt
) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = MiniJson.object();
        m.put("journeyId", journeyId);
        m.put("riskLevel", riskLevel.name());
        m.put("riskLabel", riskLevel.getLabel());
        m.put("availableBufferMinutes", availableBufferMinutes);
        m.put("bufferExceeded", bufferExceeded);
        m.put("riskScore", riskScore);
        m.put("delayMinutes", delayMinutes);
        m.put("transferTimeMinutes", transferTimeMinutes);
        m.put("firstTrainEta", firstTrainEta);
        m.put("connectingTrainDeparture", connectingTrainDeparture);
        m.put("calculationFormula", calculationFormula);
        m.put("primaryReason", primaryReason);
        m.put("uncertaintyFlags", uncertaintyFlags == null ? new ArrayList<>() : uncertaintyFlags);
        m.put("thresholdDisclaimer", thresholdDisclaimer);
        m.put("freshnessStatus", freshnessStatus);
        m.put("dataAgeMinutes", dataAgeMinutes);
        m.put("stale", stale);
        m.put("assessedAt", assessedAt);
        return m;
    }
}
