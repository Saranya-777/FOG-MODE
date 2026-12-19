package com.fogmode.model;

import com.fogmode.json.MiniJson;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Structured train-running status record with explicit data provenance and freshness tracking.
 */
public record TrainStatus(
    String trainNumber,
    String trainName,
    String station,
    String scheduledArrival,
    String estimatedArrival,
    Integer delayMinutes,
    String platform,
    String dataSource,
    boolean simulated,
    String lastUpdated,
    Long dataAgeMinutes,
    boolean stale,
    List<String> missingFields,
    List<String> validationWarnings
) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = MiniJson.object();
        m.put("trainNumber", trainNumber);
        m.put("trainName", trainName);
        m.put("station", station);
        m.put("scheduledArrival", scheduledArrival);
        m.put("estimatedArrival", estimatedArrival);
        m.put("delayMinutes", delayMinutes);
        m.put("platform", platform);
        m.put("dataSource", dataSource);
        m.put("simulated", simulated);
        m.put("lastUpdated", lastUpdated);
        m.put("dataAgeMinutes", dataAgeMinutes);
        m.put("stale", stale);
        m.put("missingFields", missingFields == null ? new ArrayList<>() : missingFields);
        m.put("validationWarnings", validationWarnings == null ? new ArrayList<>() : validationWarnings);
        return m;
    }
}
