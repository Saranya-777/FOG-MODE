package com.fogmode.provider;

import com.fogmode.json.MiniJson;
import com.fogmode.model.TrainStatus;
import com.fogmode.risk.DeterministicRiskEngine;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Simulated train-data provider for local development and innovation-challenge demonstrations.
 * Clearly marks EVERY response as SIMULATED_DEMO and never claims live railway telemetry.
 */
public class SimulatedTrainDataProvider implements TrainDataProvider {

    public static final String PROVIDER_NAME = "SIMULATED_DEMO";

    private final TrainDataValidator validator;
    private final Map<String, String> knownDemoTrains = new LinkedHashMap<>();

    public SimulatedTrainDataProvider(TrainDataValidator validator) {
        this.validator = validator;
        // Clearly marked simulated reference catalog for realistic demo storytelling
        knownDemoTrains.put("12301", "Demo Northern Express (Sample)");
        knownDemoTrains.put("12952", "Demo Western Superfast (Sample)");
        knownDemoTrains.put("12002", "Demo Fog Corridor Intercity (Sample)");
        knownDemoTrains.put("12424", "Demo Capital Mail (Sample)");
        knownDemoTrains.put("12627", "Demo Southern Link Express (Sample)");
        knownDemoTrains.put("12259", "Demo Overnight Duronto (Sample)");
        knownDemoTrains.put("14056", "Demo Brahmaputra Special (Sample)");
        knownDemoTrains.put("12802", "Demo Purushottam Demo (Sample)");
    }

    @Override
    public String getProviderName() {
        return PROVIDER_NAME;
    }

    @Override
    public boolean isSimulated() {
        return true;
    }

    @Override
    public Optional<TrainStatus> fetchTrainStatus(
        String trainNumber,
        String station,
        String fallbackScheduledArrival,
        String fallbackEstimatedArrival,
        String lastUpdatedOverride
    ) {
        Instant now = Instant.now();
        List<String> missing = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        warnings.add("Simulated sample data — not connected to a live railway status feed.");

        String normalizedNum = trainNumber == null ? "" : trainNumber.trim().toUpperCase();
        if (!validator.isValidTrainNumber(normalizedNum)) {
            warnings.add("Train number failed format validation.");
        }
        String trainName = knownDemoTrains.getOrDefault(normalizedNum, null);
        if (trainName == null) {
            warnings.add("Train not in local demo reference list; using passenger-supplied timing only (no invented name).");
        }
        if (fallbackScheduledArrival == null || fallbackScheduledArrival.isBlank()) {
            missing.add("scheduledArrival");
        }
        if (fallbackEstimatedArrival == null || fallbackEstimatedArrival.isBlank()) {
            missing.add("estimatedArrival");
        }
        if (station == null || station.isBlank()) {
            missing.add("connectingStation");
        }

        String updated = (lastUpdatedOverride != null && !lastUpdatedOverride.isBlank())
            ? lastUpdatedOverride.trim()
            : now.minus(2, ChronoUnit.MINUTES).toString();

        TrainDataValidator.FreshnessCheck freshness = validator.checkFreshness(updated, now);
        if (freshness.stale()) {
            warnings.add(freshness.message());
        }

        Integer delay = DeterministicRiskEngine.calculateDelayMinutes(fallbackScheduledArrival, fallbackEstimatedArrival);

        return Optional.of(new TrainStatus(
            normalizedNum,
            trainName,
            station,
            fallbackScheduledArrival,
            fallbackEstimatedArrival,
            delay,
            null, // Never invent platform numbers!
            PROVIDER_NAME,
            true,
            updated,
            freshness.ageMinutes(),
            freshness.stale(),
            missing,
            warnings
        ));
    }

    @Override
    public List<Map<String, Object>> getJourneyPresets() {
        Instant now = Instant.now();
        List<Map<String, Object>> presets = new ArrayList<>();

        presets.add(preset(
            "safe-express",
            "Safe Connection (Fog Cleared)",
            "LOW",
            "12301",
            "12952",
            "New Delhi Junction (NDLS) [Demo]",
            "08:00",
            "08:10",
            "09:10",
            15,
            now.minus(2, ChronoUnit.MINUTES).toString(),
            "Light delay of 10 min leaves a comfortable 45-minute buffer."
        ));

        presets.add(preset(
            "moderate-winter",
            "Moderate Risk (Dense Mist)",
            "MODERATE",
            "12002",
            "12424",
            "Kanpur Central (CNB) [Demo]",
            "10:15",
            "10:42",
            "11:15",
            15,
            now.minus(3, ChronoUnit.MINUTES).toString(),
            "27-minute fog delay compresses transfer buffer to 18 minutes."
        ));

        presets.add(preset(
            "high-dense-fog",
            "High Risk (Heavy Fog Delay)",
            "HIGH",
            "12627",
            "12259",
            "Agra Cantt (AGC) [Demo]",
            "14:00",
            "14:48",
            "15:10",
            15,
            now.minus(1, ChronoUnit.MINUTES).toString(),
            "48-minute delay leaves only 7 minutes after transfer time."
        ));

        presets.add(preset(
            "negative-exceeded",
            "Exceeded Window (Severe Fog)",
            "HIGH_NEGATIVE",
            "14056",
            "12802",
            "Prayagraj Jn (PRYJ) [Demo]",
            "06:30",
            "07:45",
            "07:40",
            15,
            now.minus(4, ChronoUnit.MINUTES).toString(),
            "75-minute delay causes a -20 minute negative buffer (window exceeded)."
        ));

        presets.add(preset(
            "stale-telemetry",
            "Stale Data Warning (45m Old)",
            "STALE_DEMO",
            "12301",
            "12424",
            "Lucknow Charbagh (LKO) [Demo]",
            "18:00",
            "18:15",
            "18:55",
            15,
            now.minus(45, ChronoUnit.MINUTES).toString(),
            "Buffer appears 25 min (MODERATE) but update is 45 minutes old."
        ));

        presets.add(preset(
            "missing-eta",
            "Missing ETA (Incomplete Info)",
            "INDETERMINATE",
            "12952",
            "12627",
            "Bhopal Jn (BPL) [Demo]",
            "20:00",
            "",
            "20:50",
            15,
            now.minus(5, ChronoUnit.MINUTES).toString(),
            "Demonstrates safe handling when first-train ETA is unavailable (never invented)."
        ));

        return presets;
    }

    private Map<String, Object> preset(
        String key,
        String title,
        String expectedRisk,
        String firstTrain,
        String connectingTrain,
        String station,
        String schedArr,
        String estArr,
        String connDep,
        int transferMin,
        String lastUpdated,
        String description
    ) {
        Map<String, Object> p = MiniJson.object();
        p.put("presetKey", key);
        p.put("title", title);
        p.put("expectedRisk", expectedRisk);
        p.put("firstTrainNumber", firstTrain);
        p.put("connectingTrainNumber", connectingTrain);
        p.put("connectingStation", station);
        p.put("firstTrainScheduledArrival", schedArr);
        p.put("firstTrainEstimatedArrival", estArr);
        p.put("connectingTrainDeparture", connDep);
        p.put("transferTimeMinutes", transferMin);
        p.put("lastDataUpdated", lastUpdated);
        p.put("description", description);
        p.put("simulated", true);
        return p;
    }
}
