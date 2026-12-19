package com.fogmode.provider;

import com.fogmode.model.TrainStatus;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Modular train-data provider contract.
 * Implementations:
 *  - SimulatedTrainDataProvider (local demo fixtures, explicitly labelled simulated)
 *  - AuthorisedTrainApiProvider (adapter for licensed railway status APIs with valid credentials)
 */
public interface TrainDataProvider {
    String getProviderName();
    boolean isSimulated();
    Optional<TrainStatus> fetchTrainStatus(String trainNumber, String station, String fallbackScheduledArrival, String fallbackEstimatedArrival, String lastUpdatedOverride);
    List<Map<String, Object>> getJourneyPresets();
}
