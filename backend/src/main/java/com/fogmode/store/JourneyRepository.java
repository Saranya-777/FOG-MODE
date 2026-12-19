package com.fogmode.store;

import com.fogmode.model.AlertRecord;
import com.fogmode.model.Journey;
import com.fogmode.model.PageResult;
import com.fogmode.model.RiskAssessment;
import com.fogmode.model.TrainStatus;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Storage contract aligned with Amazon DynamoDB single-table access patterns:
 *  - PK: USER#<userId>, SK: JOURNEY#<createdAt>#<journeyId>
 *  - PK: JOURNEY#<journeyId>, SK: ASSESSMENT#<timestamp>
 *  - PK: JOURNEY#<journeyId>, SK: ALERT#<timestamp>#<alertId>
 *  - PK: TRAIN#<trainNumber>, SK: UPDATE#<timestamp>
 */
public interface JourneyRepository {
    Journey saveJourney(Journey journey);
    Optional<Journey> findJourneyById(String journeyId);
    PageResult<Journey> listJourneysByUser(String userId, int limit, String cursor, String riskFilter);
    boolean deleteJourney(String journeyId, String userId);
    void saveRiskAssessment(String journeyId, RiskAssessment assessment, Map<String, Object> agentBundle);
    void saveTrainUpdate(TrainStatus status);
    AlertRecord saveAlert(AlertRecord alert);
    List<AlertRecord> listAlertsByJourney(String journeyId);
    Optional<AlertRecord> acknowledgeAlert(String journeyId, String alertId, String userId);
    Map<String, Object> getUserSettings(String userId);
    Map<String, Object> saveUserSettings(String userId, Map<String, Object> settings);
    boolean isHealthy();
    String getBackendName();
}
