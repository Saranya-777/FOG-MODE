package com.fogmode.model;

import com.fogmode.json.MiniJson;
import java.util.Map;

/**
 * Core Journey domain model representing a passenger's connecting train itinerary.
 */
public class Journey {
    private String id;
    private String userId;
    private String firstTrainNumber;
    private String firstTrainName;
    private String firstTrainScheduledArrival;
    private String firstTrainEstimatedArrival;
    private String connectingTrainNumber;
    private String connectingTrainName;
    private String connectingTrainDeparture;
    private String connectingStation;
    private int transferTimeMinutes;
    private String dataSource;
    private boolean simulated;
    private String lastDataUpdated;
    private String presetKey;
    private String notes;
    private String createdAt;
    private String updatedAt;
    private Map<String, Object> latestRiskAssessment;
    private Map<String, Object> latestAgentAnalysis;

    public Journey() {}

    public String getId() { return id; }
    public void setId(String id) { this.id = id; }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }

    public String getFirstTrainNumber() { return firstTrainNumber; }
    public void setFirstTrainNumber(String firstTrainNumber) { this.firstTrainNumber = firstTrainNumber; }

    public String getFirstTrainName() { return firstTrainName; }
    public void setFirstTrainName(String firstTrainName) { this.firstTrainName = firstTrainName; }

    public String getFirstTrainScheduledArrival() { return firstTrainScheduledArrival; }
    public void setFirstTrainScheduledArrival(String firstTrainScheduledArrival) { this.firstTrainScheduledArrival = firstTrainScheduledArrival; }

    public String getFirstTrainEstimatedArrival() { return firstTrainEstimatedArrival; }
    public void setFirstTrainEstimatedArrival(String firstTrainEstimatedArrival) { this.firstTrainEstimatedArrival = firstTrainEstimatedArrival; }

    public String getConnectingTrainNumber() { return connectingTrainNumber; }
    public void setConnectingTrainNumber(String connectingTrainNumber) { this.connectingTrainNumber = connectingTrainNumber; }

    public String getConnectingTrainName() { return connectingTrainName; }
    public void setConnectingTrainName(String connectingTrainName) { this.connectingTrainName = connectingTrainName; }

    public String getConnectingTrainDeparture() { return connectingTrainDeparture; }
    public void setConnectingTrainDeparture(String connectingTrainDeparture) { this.connectingTrainDeparture = connectingTrainDeparture; }

    public String getConnectingStation() { return connectingStation; }
    public void setConnectingStation(String connectingStation) { this.connectingStation = connectingStation; }

    public int getTransferTimeMinutes() { return transferTimeMinutes; }
    public void setTransferTimeMinutes(int transferTimeMinutes) { this.transferTimeMinutes = transferTimeMinutes; }

    public String getDataSource() { return dataSource; }
    public void setDataSource(String dataSource) { this.dataSource = dataSource; }

    public boolean isSimulated() { return simulated; }
    public void setSimulated(boolean simulated) { this.simulated = simulated; }

    public String getLastDataUpdated() { return lastDataUpdated; }
    public void setLastDataUpdated(String lastDataUpdated) { this.lastDataUpdated = lastDataUpdated; }

    public String getPresetKey() { return presetKey; }
    public void setPresetKey(String presetKey) { this.presetKey = presetKey; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public String getCreatedAt() { return createdAt; }
    public void setCreatedAt(String createdAt) { this.createdAt = createdAt; }

    public String getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(String updatedAt) { this.updatedAt = updatedAt; }

    public Map<String, Object> getLatestRiskAssessment() { return latestRiskAssessment; }
    public void setLatestRiskAssessment(Map<String, Object> latestRiskAssessment) { this.latestRiskAssessment = latestRiskAssessment; }

    public Map<String, Object> getLatestAgentAnalysis() { return latestAgentAnalysis; }
    public void setLatestAgentAnalysis(Map<String, Object> latestAgentAnalysis) { this.latestAgentAnalysis = latestAgentAnalysis; }

    public Map<String, Object> toMap() {
        Map<String, Object> m = MiniJson.object();
        m.put("id", id);
        m.put("userId", userId);
        m.put("firstTrainNumber", firstTrainNumber);
        m.put("firstTrainName", firstTrainName);
        m.put("firstTrainScheduledArrival", firstTrainScheduledArrival);
        m.put("firstTrainEstimatedArrival", firstTrainEstimatedArrival);
        m.put("connectingTrainNumber", connectingTrainNumber);
        m.put("connectingTrainName", connectingTrainName);
        m.put("connectingTrainDeparture", connectingTrainDeparture);
        m.put("connectingStation", connectingStation);
        m.put("transferTimeMinutes", transferTimeMinutes);
        m.put("dataSource", dataSource);
        m.put("simulated", simulated);
        m.put("lastDataUpdated", lastDataUpdated);
        m.put("presetKey", presetKey);
        m.put("notes", notes);
        m.put("createdAt", createdAt);
        m.put("updatedAt", updatedAt);
        m.put("latestRiskAssessment", latestRiskAssessment);
        m.put("latestAgentAnalysis", latestAgentAnalysis);
        return m;
    }

    public static Journey fromMap(Map<String, Object> m) {
        Journey j = new Journey();
        j.setId(MiniJson.getString(m, "id"));
        j.setUserId(MiniJson.getString(m, "userId"));
        j.setFirstTrainNumber(MiniJson.getString(m, "firstTrainNumber"));
        j.setFirstTrainName(MiniJson.getString(m, "firstTrainName"));
        j.setFirstTrainScheduledArrival(MiniJson.getString(m, "firstTrainScheduledArrival"));
        j.setFirstTrainEstimatedArrival(MiniJson.getString(m, "firstTrainEstimatedArrival"));
        j.setConnectingTrainNumber(MiniJson.getString(m, "connectingTrainNumber"));
        j.setConnectingTrainName(MiniJson.getString(m, "connectingTrainName"));
        j.setConnectingTrainDeparture(MiniJson.getString(m, "connectingTrainDeparture"));
        j.setConnectingStation(MiniJson.getString(m, "connectingStation"));
        Integer transfer = MiniJson.getInt(m, "transferTimeMinutes");
        j.setTransferTimeMinutes(transfer == null ? 0 : transfer);
        j.setDataSource(MiniJson.getString(m, "dataSource"));
        j.setSimulated(Boolean.TRUE.equals(MiniJson.getBoolean(m, "simulated")));
        j.setLastDataUpdated(MiniJson.getString(m, "lastDataUpdated"));
        j.setPresetKey(MiniJson.getString(m, "presetKey"));
        j.setNotes(MiniJson.getString(m, "notes"));
        j.setCreatedAt(MiniJson.getString(m, "createdAt"));
        j.setUpdatedAt(MiniJson.getString(m, "updatedAt"));
        j.setLatestRiskAssessment(MiniJson.getObject(m, "latestRiskAssessment"));
        j.setLatestAgentAnalysis(MiniJson.getObject(m, "latestAgentAnalysis"));
        return j;
    }
}
