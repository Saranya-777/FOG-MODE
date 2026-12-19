package com.fogmode.store;

import com.fogmode.json.MiniJson;
import com.fogmode.model.AlertRecord;
import com.fogmode.model.Journey;
import com.fogmode.model.PageResult;
import com.fogmode.model.RiskAssessment;
import com.fogmode.model.TrainStatus;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Local persistent DynamoDB-schema-compatible single-table store.
 * Mirrors Amazon DynamoDB PK/SK partitions so business logic matches production cloud access patterns.
 * Includes thread-safe JSON file persistence and a test hook to simulate database outages.
 */
public class LocalDynamoStyleRepository implements JourneyRepository {

    private final Path dataFile;
    private final boolean persistToDisk;
    private volatile boolean simulatedOutage = false;

    private final Map<String, Journey> journeys = new ConcurrentHashMap<>();
    private final Map<String, List<Map<String, Object>>> assessments = new ConcurrentHashMap<>();
    private final Map<String, List<AlertRecord>> alerts = new ConcurrentHashMap<>();
    private final Map<String, List<Map<String, Object>>> trainUpdates = new ConcurrentHashMap<>();
    private final Map<String, Map<String, Object>> userSettings = new ConcurrentHashMap<>();

    public LocalDynamoStyleRepository(Path dataDir) {
        this.persistToDisk = dataDir != null;
        this.dataFile = persistToDisk ? dataDir.resolve("fog-mode-dynamodb-local.json") : null;
        if (persistToDisk) {
            loadFromDisk();
        }
    }

    public static LocalDynamoStyleRepository inMemory() {
        return new LocalDynamoStyleRepository(null);
    }

    public void setSimulatedOutage(boolean outage) {
        this.simulatedOutage = outage;
    }

    private void checkHealth() {
        if (simulatedOutage) {
            throw new RepositoryException("Database unavailable: simulated DynamoDB outage.");
        }
    }

    @Override
    public Journey saveJourney(Journey journey) {
        checkHealth();
        if (journey == null || journey.getId() == null || journey.getId().isBlank()) {
            throw new RepositoryException("Journey and journey.id are required.");
        }
        journeys.put(journey.getId(), journey);
        persist();
        return journey;
    }

    @Override
    public Optional<Journey> findJourneyById(String journeyId) {
        checkHealth();
        if (journeyId == null) return Optional.empty();
        return Optional.ofNullable(journeys.get(journeyId));
    }

    @Override
    public PageResult<Journey> listJourneysByUser(String userId, int limit, String cursor, String riskFilter) {
        checkHealth();
        int safeLimit = Math.max(1, Math.min(100, limit));
        List<Journey> filtered = journeys.values().stream()
            .filter(j -> userId.equals(j.getUserId()))
            .filter(j -> {
                if (riskFilter == null || riskFilter.isBlank() || "ALL".equalsIgnoreCase(riskFilter)) return true;
                Map<String, Object> ra = j.getLatestRiskAssessment();
                if (ra == null) return "UNANALYZED".equalsIgnoreCase(riskFilter);
                String level = MiniJson.getString(ra, "riskLevel");
                if ("NEGATIVE".equalsIgnoreCase(riskFilter)) {
                    return Boolean.TRUE.equals(MiniJson.getBoolean(ra, "bufferExceeded"));
                }
                return riskFilter.equalsIgnoreCase(level);
            })
            .sorted(Comparator.comparing(j -> j.getCreatedAt() == null ? "" : j.getCreatedAt(), Comparator.reverseOrder()))
            .toList();

        int offset = decodeCursor(cursor);
        if (offset >= filtered.size()) {
            return new PageResult<>(List.of(), safeLimit, null, filtered.size());
        }
        int end = Math.min(filtered.size(), offset + safeLimit);
        List<Journey> page = new ArrayList<>(filtered.subList(offset, end));
        String nextCursor = end < filtered.size() ? encodeCursor(end) : null;
        return new PageResult<>(page, safeLimit, nextCursor, filtered.size());
    }

    @Override
    public boolean deleteJourney(String journeyId, String userId) {
        checkHealth();
        Journey existing = journeys.get(journeyId);
        if (existing == null) return false;
        if (!userId.equals(existing.getUserId())) return false;
        journeys.remove(journeyId);
        assessments.remove(journeyId);
        alerts.remove(journeyId);
        persist();
        return true;
    }

    @Override
    public void saveRiskAssessment(String journeyId, RiskAssessment assessment, Map<String, Object> agentBundle) {
        checkHealth();
        Map<String, Object> record = MiniJson.object();
        record.put("PK", "JOURNEY#" + journeyId);
        record.put("SK", "ASSESSMENT#" + assessment.assessedAt());
        record.put("assessment", assessment.toMap());
        record.put("agentAnalysis", agentBundle);
        assessments.computeIfAbsent(journeyId, k -> new ArrayList<>()).add(record);
        persist();
    }

    @Override
    public void saveTrainUpdate(TrainStatus status) {
        checkHealth();
        if (status == null || status.trainNumber() == null) return;
        Map<String, Object> record = status.toMap();
        record.put("PK", "TRAIN#" + status.trainNumber());
        record.put("SK", "UPDATE#" + status.lastUpdated());
        trainUpdates.computeIfAbsent(status.trainNumber(), k -> new ArrayList<>()).add(record);
        persist();
    }

    @Override
    public AlertRecord saveAlert(AlertRecord alert) {
        checkHealth();
        alerts.computeIfAbsent(alert.journeyId(), k -> new ArrayList<>()).add(0, alert);
        persist();
        return alert;
    }

    @Override
    public List<AlertRecord> listAlertsByJourney(String journeyId) {
        checkHealth();
        List<AlertRecord> list = alerts.get(journeyId);
        return list == null ? List.of() : new ArrayList<>(list);
    }

    @Override
    public Optional<AlertRecord> acknowledgeAlert(String journeyId, String alertId, String userId) {
        checkHealth();
        List<AlertRecord> list = alerts.get(journeyId);
        if (list == null) return Optional.empty();
        for (int i = 0; i < list.size(); i++) {
            AlertRecord r = list.get(i);
            if (r.id().equals(alertId) && userId.equals(r.userId())) {
                AlertRecord updated = r.withAcknowledged(true);
                list.set(i, updated);
                persist();
                return Optional.of(updated);
            }
        }
        return Optional.empty();
    }

    @Override
    public Map<String, Object> getUserSettings(String userId) {
        checkHealth();
        Map<String, Object> existing = userSettings.get(userId);
        if (existing != null) return new LinkedHashMap<>(existing);
        Map<String, Object> defaults = MiniJson.object();
        defaults.put("defaultTransferTimeMinutes", 15);
        defaults.put("staleThresholdMinutes", 15);
        defaults.put("lowRiskMinBuffer", 30);
        defaults.put("moderateRiskMinBuffer", 10);
        defaults.put("alertsEnabled", true);
        defaults.put("soundAlerts", false);
        defaults.put("autoRefreshSeconds", 30);
        defaults.put("preferredStation", "New Delhi Junction (NDLS)");
        return defaults;
    }

    @Override
    public Map<String, Object> saveUserSettings(String userId, Map<String, Object> settings) {
        checkHealth();
        Map<String, Object> merged = getUserSettings(userId);
        merged.putAll(settings);
        userSettings.put(userId, merged);
        persist();
        return new LinkedHashMap<>(merged);
    }

    @Override
    public boolean isHealthy() {
        return !simulatedOutage;
    }

    @Override
    public String getBackendName() {
        return persistToDisk ? "LOCAL_DYNAMODB_SCHEMA_FILE" : "IN_MEMORY_DYNAMODB_SCHEMA";
    }

    private String encodeCursor(int offset) {
        return Base64.getUrlEncoder().withoutPadding()
            .encodeToString(("offset:" + offset).getBytes(StandardCharsets.UTF_8));
    }

    private int decodeCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) return 0;
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            if (raw.startsWith("offset:")) {
                return Math.max(0, Integer.parseInt(raw.substring(7)));
            }
        } catch (Exception ignored) {}
        return 0;
    }

    private synchronized void persist() {
        if (!persistToDisk || dataFile == null) return;
        try {
            Files.createDirectories(dataFile.getParent());
            Map<String, Object> root = MiniJson.object();
            Map<String, Object> jMap = MiniJson.object();
            for (Map.Entry<String, Journey> e : journeys.entrySet()) {
                jMap.put(e.getKey(), e.getValue().toMap());
            }
            root.put("journeys", jMap);

            Map<String, Object> aMap = MiniJson.object();
            for (Map.Entry<String, List<AlertRecord>> e : alerts.entrySet()) {
                List<Object> arr = MiniJson.array();
                for (AlertRecord r : e.getValue()) arr.add(r.toMap());
                aMap.put(e.getKey(), arr);
            }
            root.put("alerts", aMap);

            Map<String, Object> sMap = MiniJson.object();
            sMap.putAll(userSettings);
            root.put("settings", sMap);

            Files.writeString(dataFile, MiniJson.stringifyPretty(root), StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new RepositoryException("Failed to persist local store: " + e.getMessage(), e);
        }
    }

    private synchronized void loadFromDisk() {
        if (dataFile == null || !Files.exists(dataFile)) return;
        try {
            String content = Files.readString(dataFile, StandardCharsets.UTF_8);
            if (content.isBlank()) return;
            Map<String, Object> root = MiniJson.parseObject(content);

            Map<String, Object> jMap = MiniJson.getObject(root, "journeys");
            if (jMap != null) {
                for (Map.Entry<String, Object> e : jMap.entrySet()) {
                    if (e.getValue() instanceof Map<?, ?> m) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> cast = (Map<String, Object>) m;
                        journeys.put(e.getKey(), Journey.fromMap(cast));
                    }
                }
            }

            Map<String, Object> aMap = MiniJson.getObject(root, "alerts");
            if (aMap != null) {
                for (Map.Entry<String, Object> e : aMap.entrySet()) {
                    if (e.getValue() instanceof List<?> list) {
                        List<AlertRecord> parsed = new ArrayList<>();
                        for (Object item : list) {
                            if (item instanceof Map<?, ?> m) {
                                @SuppressWarnings("unchecked")
                                Map<String, Object> cast = (Map<String, Object>) m;
                                parsed.add(AlertRecord.fromMap(cast));
                            }
                        }
                        alerts.put(e.getKey(), parsed);
                    }
                }
            }

            Map<String, Object> sMap = MiniJson.getObject(root, "settings");
            if (sMap != null) {
                for (Map.Entry<String, Object> e : sMap.entrySet()) {
                    if (e.getValue() instanceof Map<?, ?> m) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> cast = (Map<String, Object>) m;
                        userSettings.put(e.getKey(), new LinkedHashMap<>(cast));
                    }
                }
            }
        } catch (Exception ignored) {
            // Start cleanly if existing local file is corrupt
        }
    }
}
