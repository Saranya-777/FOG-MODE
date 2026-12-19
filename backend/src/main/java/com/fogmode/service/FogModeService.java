package com.fogmode.service;

import com.fogmode.agents.AgentOrchestrator;
import com.fogmode.json.MiniJson;
import com.fogmode.logging.StructuredLogger;
import com.fogmode.model.AlertRecord;
import com.fogmode.model.Journey;
import com.fogmode.model.PageResult;
import com.fogmode.model.RiskAssessment;
import com.fogmode.model.RiskLevel;
import com.fogmode.model.TrainStatus;
import com.fogmode.provider.TrainDataProvider;
import com.fogmode.provider.TrainDataValidator;
import com.fogmode.risk.DeterministicRiskEngine;
import com.fogmode.security.AuthContext;
import com.fogmode.security.AuthService;
import com.fogmode.store.JourneyRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Stateless application service coordinating validation, train data provider,
 * deterministic risk calculation, three Claude AI agents, DynamoDB-style storage,
 * alert history, and user-specific access control.
 */
public class FogModeService {

    private final JourneyRepository repository;
    private final TrainDataProvider trainDataProvider;
    private final TrainDataValidator validator;
    private final DeterministicRiskEngine riskEngine;
    private final AgentOrchestrator agentOrchestrator;
    private final AuthService authService;
    private final StructuredLogger logger;

    public FogModeService(
        JourneyRepository repository,
        TrainDataProvider trainDataProvider,
        TrainDataValidator validator,
        DeterministicRiskEngine riskEngine,
        AgentOrchestrator agentOrchestrator,
        AuthService authService,
        StructuredLogger logger
    ) {
        this.repository = repository;
        this.trainDataProvider = trainDataProvider;
        this.validator = validator;
        this.riskEngine = riskEngine;
        this.agentOrchestrator = agentOrchestrator;
        this.authService = authService;
        this.logger = logger;
    }

    public Journey createJourney(AuthContext user, Map<String, Object> body) {
        String firstTrain = trimOrNull(MiniJson.getString(body, "firstTrainNumber"));
        String connectingTrain = trimOrNull(MiniJson.getString(body, "connectingTrainNumber"));
        String station = trimOrNull(MiniJson.getString(body, "connectingStation"));
        String schedArr = trimOrNull(MiniJson.getString(body, "firstTrainScheduledArrival"));
        String estArr = trimOrNull(MiniJson.getString(body, "firstTrainEstimatedArrival"));
        String connDep = trimOrNull(MiniJson.getString(body, "connectingTrainDeparture"));
        Integer transferMin = MiniJson.getInt(body, "transferTimeMinutes");
        if (transferMin == null) transferMin = 15;
        String lastDataUpdated = trimOrNull(MiniJson.getString(body, "lastDataUpdated"));
        String presetKey = trimOrNull(MiniJson.getString(body, "presetKey"));
        String notes = trimOrNull(MiniJson.getString(body, "notes"));

        List<String> errors = validator.validateJourneyInput(
            firstTrain, connectingTrain, station, schedArr, estArr, connDep, transferMin
        );
        if (!errors.isEmpty()) {
            throw new ValidationException("Journey validation failed", errors);
        }

        TrainStatus status = null;
        try {
            status = trainDataProvider.fetchTrainStatus(firstTrain, station, schedArr, estArr, lastDataUpdated).orElse(null);
            if (status != null) {
                repository.saveTrainUpdate(status);
            }
        } catch (Exception e) {
            logger.warn("train_provider_fallback", Map.of("trainNumber", firstTrain, "error", e.getMessage()));
        }

        Instant now = Instant.now();
        Journey journey = new Journey();
        journey.setId("jrn-" + UUID.randomUUID().toString().substring(0, 8));
        journey.setUserId(user.userId());
        journey.setFirstTrainNumber(firstTrain.toUpperCase());
        journey.setFirstTrainName(status != null ? status.trainName() : null);
        journey.setFirstTrainScheduledArrival(schedArr);
        journey.setFirstTrainEstimatedArrival(estArr);
        journey.setConnectingTrainNumber(connectingTrain.toUpperCase());
        journey.setConnectingTrainName(null); // Never invent connecting train name
        journey.setConnectingTrainDeparture(connDep);
        journey.setConnectingStation(station);
        journey.setTransferTimeMinutes(transferMin);
        journey.setDataSource(trainDataProvider.getProviderName());
        journey.setSimulated(trainDataProvider.isSimulated());
        journey.setLastDataUpdated(lastDataUpdated != null ? lastDataUpdated
            : (status != null ? status.lastUpdated() : now.toString()));
        journey.setPresetKey(presetKey);
        journey.setNotes(notes);
        journey.setCreatedAt(now.toString());
        journey.setUpdatedAt(now.toString());

        // Compute immediate deterministic risk snapshot on create so dashboards stay accurate
        RiskAssessment initialRisk = riskEngine.assess(journey, now);
        journey.setLatestRiskAssessment(initialRisk.toMap());

        repository.saveJourney(journey);
        logger.info("journey_created", Map.of(
            "journeyId", journey.getId(),
            "userId", user.userId(),
            "firstTrain", journey.getFirstTrainNumber(),
            "connectingTrain", journey.getConnectingTrainNumber(),
            "riskLevel", initialRisk.riskLevel().name()
        ));
        return journey;
    }

    public PageResult<Journey> listJourneys(AuthContext user, int limit, String cursor, String riskFilter) {
        return repository.listJourneysByUser(user.userId(), limit, cursor, riskFilter);
    }

    public Journey getJourney(AuthContext user, String journeyId) {
        Journey journey = repository.findJourneyById(journeyId)
            .orElseThrow(() -> new NotFoundException("Journey not found: " + journeyId));
        authService.assertOwnership(user, journey.getUserId());
        return journey;
    }

    public void deleteJourney(AuthContext user, String journeyId) {
        Journey journey = getJourney(user, journeyId);
        repository.deleteJourney(journey.getId(), user.userId());
        logger.info("journey_deleted", Map.of("journeyId", journeyId, "userId", user.userId()));
    }

    public Map<String, Object> analyzeJourney(AuthContext user, String journeyId, Map<String, Object> overrides) {
        Journey journey = getJourney(user, journeyId);
        Instant now = Instant.now();

        // Optional live refresh overrides supplied in POST /analyze body
        if (overrides != null) {
            if (overrides.containsKey("firstTrainEstimatedArrival")) {
                String newEta = trimOrNull(MiniJson.getString(overrides, "firstTrainEstimatedArrival"));
                if (newEta != null && !TrainDataValidator.isSupportedTimeFormat(newEta)) {
                    throw new ValidationException("Invalid estimated arrival format", List.of("Use HH:mm or ISO-8601 format."));
                }
                journey.setFirstTrainEstimatedArrival(newEta);
            }
            if (overrides.containsKey("connectingTrainDeparture")) {
                String newDep = trimOrNull(MiniJson.getString(overrides, "connectingTrainDeparture"));
                if (newDep != null && !TrainDataValidator.isSupportedTimeFormat(newDep)) {
                    throw new ValidationException("Invalid connecting departure format", List.of("Use HH:mm or ISO-8601 format."));
                }
                journey.setConnectingTrainDeparture(newDep);
            }
            if (overrides.containsKey("transferTimeMinutes")) {
                Integer transfer = MiniJson.getInt(overrides, "transferTimeMinutes");
                if (transfer == null || transfer < 0 || transfer > 360) {
                    throw new ValidationException("Invalid transfer time", List.of("Transfer time must be 0–360 minutes."));
                }
                journey.setTransferTimeMinutes(transfer);
            }
            if (overrides.containsKey("lastDataUpdated")) {
                String updated = trimOrNull(MiniJson.getString(overrides, "lastDataUpdated"));
                if (updated != null) journey.setLastDataUpdated(updated);
            }
        }

        // Refresh provider telemetry (preserving explicit simulated flag)
        TrainStatus trainStatus = null;
        try {
            trainStatus = trainDataProvider.fetchTrainStatus(
                journey.getFirstTrainNumber(),
                journey.getConnectingStation(),
                journey.getFirstTrainScheduledArrival(),
                journey.getFirstTrainEstimatedArrival(),
                journey.getLastDataUpdated()
            ).orElse(null);
            if (trainStatus != null) {
                repository.saveTrainUpdate(trainStatus);
            }
        } catch (Exception e) {
            logger.warn("provider_fetch_failed", Map.of("journeyId", journeyId, "error", e.getMessage()));
        }

        // Step 1: Deterministic Java calculation (source of truth!)
        RiskAssessment assessment = riskEngine.assess(journey, now);

        // Step 2: Optional verified alternatives (only if explicitly supplied; never fabricated!)
        List<Map<String, Object>> verifiedAlternatives = new ArrayList<>();
        if (overrides != null) {
            List<Object> rawAlts = MiniJson.getList(overrides, "verifiedAlternatives");
            if (rawAlts != null) {
                for (Object item : rawAlts) {
                    if (item instanceof Map<?, ?> m) {
                        @SuppressWarnings("unchecked")
                        Map<String, Object> cast = (Map<String, Object>) m;
                        verifiedAlternatives.add(cast);
                    }
                }
            }
        }

        // Step 3: Run all three Claude AI agents sequentially
        AgentOrchestrator.AnalysisBundle bundle = agentOrchestrator.runAll(
            journey, trainStatus, assessment, verifiedAlternatives, now
        );

        Map<String, Object> assessmentMap = assessment.toMap();
        Map<String, Object> bundleMap = bundle.toMap();

        journey.setLatestRiskAssessment(assessmentMap);
        journey.setLatestAgentAnalysis(bundleMap);
        journey.setUpdatedAt(now.toString());
        repository.saveJourney(journey);
        repository.saveRiskAssessment(journey.getId(), assessment, bundleMap);

        // Generate alert record based on risk tier / staleness
        AlertRecord generatedAlert = createAlertForAssessment(journey, assessment, bundle.overallMode(), now);
        repository.saveAlert(generatedAlert);

        logger.info("journey_analyzed", Map.of(
            "journeyId", journey.getId(),
            "riskLevel", assessment.riskLevel().name(),
            "bufferMinutes", assessment.availableBufferMinutes() == null ? "null" : assessment.availableBufferMinutes(),
            "aiMode", bundle.overallMode(),
            "stale", assessment.stale()
        ));

        Map<String, Object> response = MiniJson.object();
        response.put("journey", journey.toMap());
        response.put("riskAssessment", assessmentMap);
        response.put("trainStatus", trainStatus != null ? trainStatus.toMap() : null);
        response.put("agents", bundleMap);
        response.put("latestAlert", generatedAlert.toMap());
        response.put("dataFreshness", Map.of(
            "status", assessment.freshnessStatus(),
            "ageMinutes", assessment.dataAgeMinutes() == null ? -1 : assessment.dataAgeMinutes(),
            "stale", assessment.stale(),
            "staleThresholdMinutes", validator.getStaleThresholdMinutes(),
            "lastUpdated", journey.getLastDataUpdated() == null ? "" : journey.getLastDataUpdated()
        ));
        return response;
    }

    public List<AlertRecord> getAlerts(AuthContext user, String journeyId) {
        getJourney(user, journeyId); // Ownership check
        return repository.listAlertsByJourney(journeyId);
    }

    public AlertRecord acknowledgeAlert(AuthContext user, String journeyId, String alertId) {
        getJourney(user, journeyId); // Ownership check
        return repository.acknowledgeAlert(journeyId, alertId, user.userId())
            .orElseThrow(() -> new NotFoundException("Alert not found: " + alertId));
    }

    public Map<String, Object> getDashboardSummary(AuthContext user) {
        PageResult<Journey> all = repository.listJourneysByUser(user.userId(), 100, null, null);
        int total = all.totalCount();
        int low = 0;
        int moderate = 0;
        int high = 0;
        int negative = 0;
        int indeterminate = 0;
        int staleCount = 0;
        int unackAlerts = 0;

        for (Journey j : all.items()) {
            Map<String, Object> ra = j.getLatestRiskAssessment();
            if (ra != null) {
                String level = MiniJson.getString(ra, "riskLevel");
                if ("LOW".equals(level)) low++;
                else if ("MODERATE".equals(level)) moderate++;
                else if ("HIGH".equals(level)) high++;
                else indeterminate++;
                if (Boolean.TRUE.equals(MiniJson.getBoolean(ra, "bufferExceeded"))) negative++;
                if (Boolean.TRUE.equals(MiniJson.getBoolean(ra, "stale"))) staleCount++;
            } else {
                indeterminate++;
            }
            for (AlertRecord a : repository.listAlertsByJourney(j.getId())) {
                if (!a.acknowledged()) unackAlerts++;
            }
        }

        List<Map<String, Object>> recent = all.items().stream().limit(6).map(Journey::toMap).toList();
        Map<String, Object> summary = MiniJson.object();
        summary.put("totalJourneys", total);
        summary.put("safeConnections", low);
        summary.put("moderateRiskConnections", moderate);
        summary.put("highRiskConnections", high);
        summary.put("negativeBufferConnections", negative);
        summary.put("indeterminateConnections", indeterminate);
        summary.put("staleDataWarnings", staleCount);
        summary.put("unacknowledgedAlerts", unackAlerts);
        summary.put("recentJourneys", recent);
        summary.put("dataProvider", trainDataProvider.getProviderName());
        summary.put("simulatedData", trainDataProvider.isSimulated());
        summary.put("storageBackend", repository.getBackendName());
        summary.put("lastUpdated", Instant.now().toString());
        summary.put("thresholdDisclaimer", DeterministicRiskEngine.THRESHOLD_DISCLAIMER);
        return summary;
    }

    public Map<String, Object> exportJourneyReport(AuthContext user, String journeyId) {
        Journey j = getJourney(user, journeyId);
        List<AlertRecord> alerts = repository.listAlertsByJourney(journeyId);
        Map<String, Object> report = MiniJson.object();
        report.put("reportFormat", "fog-mode-journey-report/v1");
        report.put("generatedAt", Instant.now().toString());
        report.put("storageTarget", "Amazon S3 (simulated local download)");
        report.put("journey", j.toMap());
        report.put("alerts", alerts.stream().map(AlertRecord::toMap).toList());
        report.put("disclaimer", "FOG MODE demo report. Verify live railway information before travel.");
        return report;
    }

    public Map<String, Object> getSettings(AuthContext user) {
        return repository.getUserSettings(user.userId());
    }

    public Map<String, Object> updateSettings(AuthContext user, Map<String, Object> updates) {
        Map<String, Object> sanitized = MiniJson.object();
        Integer defTransfer = MiniJson.getInt(updates, "defaultTransferTimeMinutes");
        if (defTransfer != null && defTransfer >= 0 && defTransfer <= 360) {
            sanitized.put("defaultTransferTimeMinutes", defTransfer);
        }
        Integer stale = MiniJson.getInt(updates, "staleThresholdMinutes");
        if (stale != null && stale >= 1 && stale <= 180) {
            sanitized.put("staleThresholdMinutes", stale);
        }
        Boolean alerts = MiniJson.getBoolean(updates, "alertsEnabled");
        if (alerts != null) sanitized.put("alertsEnabled", alerts);
        Boolean sound = MiniJson.getBoolean(updates, "soundAlerts");
        if (sound != null) sanitized.put("soundAlerts", sound);
        Integer refresh = MiniJson.getInt(updates, "autoRefreshSeconds");
        if (refresh != null && refresh >= 10 && refresh <= 300) {
            sanitized.put("autoRefreshSeconds", refresh);
        }
        String station = trimOrNull(MiniJson.getString(updates, "preferredStation"));
        if (station != null && validator.isValidStation(station)) {
            sanitized.put("preferredStation", station);
        }
        return repository.saveUserSettings(user.userId(), sanitized);
    }

    public List<Map<String, Object>> getPresets() {
        return trainDataProvider.getJourneyPresets();
    }

    public List<Map<String, Object>> getAgentsStatus() {
        return agentOrchestrator.describeAgents();
    }

    public void seedDemoDataIfEmpty(AuthContext demoUser) {
        PageResult<Journey> existing = repository.listJourneysByUser(demoUser.userId(), 1, null, null);
        if (existing.totalCount() > 0) return;

        Instant now = Instant.now();
        List<Map<String, Object>> seedSpecs = List.of(
            seedSpec("12301", "12952", "New Delhi Junction (NDLS) [Demo]", "08:00", "08:10", "09:10", 15,
                now.minus(2, ChronoUnit.MINUTES).toString(), "safe-express", "Fog cleared north of Aligarh. Sample demo journey."),
            seedSpec("12002", "12424", "Kanpur Central (CNB) [Demo]", "10:15", "10:42", "11:15", 15,
                now.minus(3, ChronoUnit.MINUTES).toString(), "moderate-winter", "Dense morning mist; buffer narrowed to 18 min."),
            seedSpec("12627", "12259", "Agra Cantt (AGC) [Demo]", "14:00", "14:48", "15:10", 15,
                now.minus(1, ChronoUnit.MINUTES).toString(), "high-dense-fog", "Heavy fog delay leaves only 7 min after transfer."),
            seedSpec("14056", "12802", "Prayagraj Jn (PRYJ) [Demo]", "06:30", "07:45", "07:40", 15,
                now.minus(4, ChronoUnit.MINUTES).toString(), "negative-exceeded", "Transfer window exceeded by 20 min (demo preset).")
        );

        for (Map<String, Object> spec : seedSpecs) {
            Journey created = createJourney(demoUser, spec);
            analyzeJourney(demoUser, created.getId(), null);
        }
        logger.info("demo_data_seeded", Map.of("count", seedSpecs.size(), "userId", demoUser.userId()));
    }

    private AlertRecord createAlertForAssessment(Journey j, RiskAssessment ra, String aiMode, Instant now) {
        String severity;
        String title;
        String msg;
        if (ra.stale()) {
            severity = "WARNING";
            title = "Stale Train Telemetry Detected";
            msg = "Train " + j.getFirstTrainNumber() + " data is " + ra.dataAgeMinutes() + " min old. " + ra.primaryReason();
        } else if (ra.bufferExceeded()) {
            severity = "CRITICAL";
            title = "Transfer Window Exceeded (" + ra.availableBufferMinutes() + " min)";
            msg = ra.primaryReason() + " Verify official enquiry channels for alternate options.";
        } else if (ra.riskLevel() == RiskLevel.HIGH) {
            severity = "CRITICAL";
            title = "High Connection Risk (" + ra.availableBufferMinutes() + " min buffer)";
            msg = ra.primaryReason();
        } else if (ra.riskLevel() == RiskLevel.MODERATE) {
            severity = "WARNING";
            title = "Moderate Connection Risk (" + ra.availableBufferMinutes() + " min buffer)";
            msg = ra.primaryReason();
        } else if (ra.riskLevel() == RiskLevel.INDETERMINATE) {
            severity = "INFO";
            title = "Incomplete Timing Data";
            msg = ra.primaryReason();
        } else {
            severity = "INFO";
            title = "Connection Looks Safe (" + ra.availableBufferMinutes() + " min buffer)";
            msg = ra.primaryReason();
        }
        return new AlertRecord(
            "alt-" + UUID.randomUUID().toString().substring(0, 8),
            j.getId(),
            j.getUserId(),
            severity,
            title,
            msg,
            aiMode,
            false,
            now.toString()
        );
    }

    private Map<String, Object> seedSpec(
        String fNum, String cNum, String station, String sched, String eta, String dep, int transfer,
        String updated, String preset, String notes
    ) {
        Map<String, Object> m = MiniJson.object();
        m.put("firstTrainNumber", fNum);
        m.put("connectingTrainNumber", cNum);
        m.put("connectingStation", station);
        m.put("firstTrainScheduledArrival", sched);
        m.put("firstTrainEstimatedArrival", eta);
        m.put("connectingTrainDeparture", dep);
        m.put("transferTimeMinutes", transfer);
        m.put("lastDataUpdated", updated);
        m.put("presetKey", preset);
        m.put("notes", notes);
        return m;
    }

    private static String trimOrNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    public static class ValidationException extends RuntimeException {
        private final List<String> details;
        public ValidationException(String message, List<String> details) {
            super(message);
            this.details = details;
        }
        public List<String> getDetails() { return details; }
    }

    public static class NotFoundException extends RuntimeException {
        public NotFoundException(String message) { super(message); }
    }
}
