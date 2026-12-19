package com.fogmode.tests;

import com.fogmode.agents.AgentExecutionMode;
import com.fogmode.agents.AgentOrchestrator;
import com.fogmode.agents.ClaudeClient;
import com.fogmode.agents.ClaudeConfig;
import com.fogmode.agents.ConnectionRiskAgent;
import com.fogmode.agents.PassengerAssistantAgent;
import com.fogmode.agents.TrainIntelligenceAgent;
import com.fogmode.json.MiniJson;
import com.fogmode.logging.StructuredLogger;
import com.fogmode.model.Journey;
import com.fogmode.model.RiskAssessment;
import com.fogmode.model.RiskLevel;
import com.fogmode.provider.AuthorisedTrainApiProvider;
import com.fogmode.provider.ProviderUnavailableException;
import com.fogmode.provider.SimulatedTrainDataProvider;
import com.fogmode.provider.TrainDataValidator;
import com.fogmode.risk.DeterministicRiskEngine;
import com.fogmode.security.AuthContext;
import com.fogmode.security.AuthService;
import com.fogmode.security.RateLimiter;
import com.fogmode.server.FogModeHttpServer;
import com.fogmode.service.FogModeService;
import com.fogmode.store.IdempotencyStore;
import com.fogmode.store.LocalDynamoStyleRepository;
import com.fogmode.store.RepositoryException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;

/**
 * Comprehensive zero-dependency automated test runner for FOG MODE.
 * Covers all 12 mandatory scenarios plus overnight rollover, Cognito fail-closed auth,
 * Agent 3 verified-alternatives invariant, and AuthorisedTrainApiProvider safety checks.
 */
public class FogModeTestSuite {

    private static int passed = 0;
    private static int failed = 0;

    public static void main(String[] args) {
        System.out.println("============================================================");
        System.out.println("  FOG MODE – Automated Test Suite (16 Scenarios)");
        System.out.println("============================================================");

        run("01. Safe connection (LOW, buffer >= 30m)", FogModeTestSuite::testSafeConnection);
        run("02. Moderate-risk connection (MODERATE, 10–29m)", FogModeTestSuite::testModerateRisk);
        run("03. High-risk connection (HIGH, < 10m)", FogModeTestSuite::testHighRisk);
        run("04. Negative connection buffer (window exceeded)", FogModeTestSuite::testNegativeBuffer);
        run("05. Invalid train number rejected", FogModeTestSuite::testInvalidTrainNumber);
        run("06. Missing information handled without invention", FogModeTestSuite::testMissingInformation);
        run("07. Stale train data flagged across engine & agents", FogModeTestSuite::testStaleTrainData);
        run("08. Claude API unavailable triggers honest demo fallback", FogModeTestSuite::testClaudeUnavailable);
        run("09. Invalid Claude response rejected & falls back safely", FogModeTestSuite::testInvalidClaudeResponse);
        run("10. Database failure raises RepositoryException & HTTP 503", FogModeTestSuite::testDatabaseFailure);
        run("11. Duplicate request protection via Idempotency-Key", FogModeTestSuite::testDuplicateRequests);
        run("12. User access restrictions (cross-user isolation 403)", FogModeTestSuite::testUserAccessRestrictions);
        run("13. Overnight date rollover (23:40 -> 00:30)", FogModeTestSuite::testOvernightRollover);
        run("14. Cognito-enforced mode fails closed with HTTP 401", FogModeTestSuite::testCognitoEnforcedAuth);
        run("15. Agent 3 rejects fabricated verifiedAlternativesUsed", FogModeTestSuite::testAgent3VerifiedAlternativesRule);
        run("16. Authorised API provider refuses unconfigured calls", FogModeTestSuite::testAuthorisedProviderSafety);

        System.out.println("------------------------------------------------------------");
        System.out.printf("  RESULT: %d passed, %d failed (total: %d)%n", passed, failed, passed + failed);
        System.out.println("============================================================");
        if (failed > 0) {
            System.exit(1);
        }
    }

    private static void run(String name, ThrowingRunnable test) {
        try {
            test.run();
            passed++;
            System.out.println("  [PASS] " + name);
        } catch (Throwable t) {
            failed++;
            System.out.println("  [FAIL] " + name + " -> " + t.getMessage());
        }
    }

    private static TestHarness createHarness(ClaudeClient claudeClient, boolean cognitoEnforced) {
        TrainDataValidator validator = new TrainDataValidator(15);
        SimulatedTrainDataProvider provider = new SimulatedTrainDataProvider(validator);
        DeterministicRiskEngine riskEngine = new DeterministicRiskEngine(15);
        AgentOrchestrator orchestrator = new AgentOrchestrator(
            new TrainIntelligenceAgent(claudeClient, validator),
            new ConnectionRiskAgent(claudeClient),
            new PassengerAssistantAgent(claudeClient),
            claudeClient
        );
        LocalDynamoStyleRepository repo = LocalDynamoStyleRepository.inMemory();
        AuthService auth = new AuthService(cognitoEnforced);
        StructuredLogger logger = new StructuredLogger("test", true);
        FogModeService service = new FogModeService(repo, provider, validator, riskEngine, orchestrator, auth, logger);
        return new TestHarness(service, repo, auth, provider, riskEngine, orchestrator, validator);
    }

    private static ClaudeClient demoClaude() {
        return new ClaudeClient() {
            @Override public boolean isLiveConfigured() { return false; }
            @Override public String getConfiguredModel() { return "demo-test"; }
            @Override public String call(String s, String u) { throw new IllegalStateException("Should not call in demo"); }
        };
    }

    // 1. Safe Connection
    private static void testSafeConnection() {
        TestHarness h = createHarness(demoClaude(), false);
        AuthContext user = h.auth.getDemoFallbackContext();
        Journey j = h.service.createJourney(user, Map.of(
            "firstTrainNumber", "12301",
            "connectingTrainNumber", "12952",
            "connectingStation", "New Delhi Junction",
            "firstTrainScheduledArrival", "08:00",
            "firstTrainEstimatedArrival", "08:10",
            "connectingTrainDeparture", "09:10",
            "transferTimeMinutes", 15
        ));
        Map<String, Object> result = h.service.analyzeJourney(user, j.getId(), null);
        Map<String, Object> ra = MiniJson.getObject(result, "riskAssessment");
        assertEq("LOW", MiniJson.getString(ra, "riskLevel"), "riskLevel");
        assertEq(45, MiniJson.getInt(ra, "availableBufferMinutes"), "buffer");
        assertEq(false, MiniJson.getBoolean(ra, "bufferExceeded"), "bufferExceeded");
        assertEq(10, MiniJson.getInt(ra, "delayMinutes"), "delay");
        Map<String, Object> agents = MiniJson.getObject(result, "agents");
        assertEq("DEMO_SIMULATED", MiniJson.getString(agents, "overallMode"), "aiMode");
    }

    // 2. Moderate Risk
    private static void testModerateRisk() {
        TestHarness h = createHarness(demoClaude(), false);
        AuthContext user = h.auth.getDemoFallbackContext();
        Journey j = h.service.createJourney(user, Map.of(
            "firstTrainNumber", "12002",
            "connectingTrainNumber", "12424",
            "connectingStation", "Kanpur Central",
            "firstTrainScheduledArrival", "10:15",
            "firstTrainEstimatedArrival", "10:42",
            "connectingTrainDeparture", "11:15",
            "transferTimeMinutes", 15
        ));
        RiskAssessment ra = h.riskEngine.assess(j, Instant.now());
        assertEq(RiskLevel.MODERATE, ra.riskLevel(), "riskLevel");
        assertEq(18, ra.availableBufferMinutes(), "buffer");
        assertTrue(!ra.bufferExceeded(), "should not be exceeded");
    }

    // 3. High Risk (0-9 min)
    private static void testHighRisk() {
        TestHarness h = createHarness(demoClaude(), false);
        AuthContext user = h.auth.getDemoFallbackContext();
        Journey j = h.service.createJourney(user, Map.of(
            "firstTrainNumber", "12627",
            "connectingTrainNumber", "12259",
            "connectingStation", "Agra Cantt",
            "firstTrainScheduledArrival", "14:00",
            "firstTrainEstimatedArrival", "14:48",
            "connectingTrainDeparture", "15:10",
            "transferTimeMinutes", 15
        ));
        RiskAssessment ra = h.riskEngine.assess(j, Instant.now());
        assertEq(RiskLevel.HIGH, ra.riskLevel(), "riskLevel");
        assertEq(7, ra.availableBufferMinutes(), "buffer");
        assertTrue(!ra.bufferExceeded(), "7m is tight but not negative");
    }

    // 4. Negative Buffer
    private static void testNegativeBuffer() {
        TestHarness h = createHarness(demoClaude(), false);
        AuthContext user = h.auth.getDemoFallbackContext();
        Journey j = h.service.createJourney(user, Map.of(
            "firstTrainNumber", "14056",
            "connectingTrainNumber", "12802",
            "connectingStation", "Prayagraj Jn",
            "firstTrainScheduledArrival", "06:30",
            "firstTrainEstimatedArrival", "07:45",
            "connectingTrainDeparture", "07:40",
            "transferTimeMinutes", 15
        ));
        Map<String, Object> result = h.service.analyzeJourney(user, j.getId(), null);
        Map<String, Object> ra = MiniJson.getObject(result, "riskAssessment");
        assertEq("HIGH", MiniJson.getString(ra, "riskLevel"), "riskLevel");
        assertEq(-20, MiniJson.getInt(ra, "availableBufferMinutes"), "negative buffer");
        assertEq(true, MiniJson.getBoolean(ra, "bufferExceeded"), "bufferExceeded must be true");
        Map<String, Object> alert = MiniJson.getObject(result, "latestAlert");
        assertEq("CRITICAL", MiniJson.getString(alert, "severity"), "alert severity");
    }

    // 5. Invalid train number
    private static void testInvalidTrainNumber() {
        TestHarness h = createHarness(demoClaude(), false);
        AuthContext user = h.auth.getDemoFallbackContext();
        boolean threw = false;
        try {
            h.service.createJourney(user, Map.of(
                "firstTrainNumber", "00000",
                "connectingTrainNumber", "X",
                "connectingStation", "NDLS",
                "firstTrainScheduledArrival", "08:00",
                "firstTrainEstimatedArrival", "08:15",
                "connectingTrainDeparture", "09:00",
                "transferTimeMinutes", 15
            ));
        } catch (FogModeService.ValidationException e) {
            threw = e.getDetails().size() >= 2;
        }
        assertTrue(threw, "Expected ValidationException for invalid train numbers");
    }

    // 6. Missing information
    private static void testMissingInformation() {
        TestHarness h = createHarness(demoClaude(), false);
        AuthContext user = h.auth.getDemoFallbackContext();
        Journey j = h.service.createJourney(user, Map.of(
            "firstTrainNumber", "12952",
            "connectingTrainNumber", "12627",
            "connectingStation", "Bhopal Jn",
            "firstTrainScheduledArrival", "20:00",
            "connectingTrainDeparture", "20:50",
            "transferTimeMinutes", 15
        ));
        Map<String, Object> result = h.service.analyzeJourney(user, j.getId(), null);
        Map<String, Object> ra = MiniJson.getObject(result, "riskAssessment");
        assertEq("INDETERMINATE", MiniJson.getString(ra, "riskLevel"), "riskLevel");
        assertTrue(ra.get("availableBufferMinutes") == null, "buffer must be null when ETA missing");
        Map<String, Object> intelOut = MiniJson.getObject(
            MiniJson.getObject(MiniJson.getObject(result, "agents"), "trainIntelligence"), "output"
        );
        assertEq("PARTIAL", MiniJson.getString(intelOut, "dataQuality"), "dataQuality");
        List<Object> missing = MiniJson.getList(intelOut, "missingFields");
        assertTrue(missing != null && missing.contains("firstTrainEstimatedArrival"), "must flag missing ETA");
    }

    // 7. Stale train data
    private static void testStaleTrainData() {
        TestHarness h = createHarness(demoClaude(), false);
        AuthContext user = h.auth.getDemoFallbackContext();
        String oldTs = Instant.now().minus(45, ChronoUnit.MINUTES).toString();
        Journey j = h.service.createJourney(user, Map.of(
            "firstTrainNumber", "12301",
            "connectingTrainNumber", "12424",
            "connectingStation", "Lucknow",
            "firstTrainScheduledArrival", "18:00",
            "firstTrainEstimatedArrival", "18:15",
            "connectingTrainDeparture", "18:55",
            "transferTimeMinutes", 15,
            "lastDataUpdated", oldTs
        ));
        Map<String, Object> result = h.service.analyzeJourney(user, j.getId(), null);
        Map<String, Object> ra = MiniJson.getObject(result, "riskAssessment");
        assertEq(true, MiniJson.getBoolean(ra, "stale"), "stale flag");
        assertEq("STALE", MiniJson.getString(ra, "freshnessStatus"), "freshnessStatus");
        Map<String, Object> intelOut = MiniJson.getObject(
            MiniJson.getObject(MiniJson.getObject(result, "agents"), "trainIntelligence"), "output"
        );
        assertEq("STALE", MiniJson.getString(intelOut, "dataQuality"), "Agent 1 dataQuality must be STALE");
    }

    // 8. Claude API unavailable
    private static void testClaudeUnavailable() {
        ClaudeClient failingClient = new ClaudeClient() {
            @Override public boolean isLiveConfigured() { return true; }
            @Override public String getConfiguredModel() { return "claude-test"; }
            @Override public String call(String s, String u) throws ClaudeApiException {
                throw new ClaudeApiException("Simulated HTTP 503 Anthropic outage", true);
            }
        };
        TestHarness h = createHarness(failingClient, false);
        AuthContext user = h.auth.getDemoFallbackContext();
        Journey j = h.service.createJourney(user, Map.of(
            "firstTrainNumber", "12301",
            "connectingTrainNumber", "12952",
            "connectingStation", "NDLS",
            "firstTrainScheduledArrival", "08:00",
            "firstTrainEstimatedArrival", "08:10",
            "connectingTrainDeparture", "09:10",
            "transferTimeMinutes", 15
        ));
        Map<String, Object> result = h.service.analyzeJourney(user, j.getId(), null);
        Map<String, Object> agents = MiniJson.getObject(result, "agents");
        assertEq("DEMO_FALLBACK_API_ERROR", MiniJson.getString(agents, "overallMode"), "fallback mode");
        assertEq(true, MiniJson.getBoolean(agents, "simulated"), "must be marked simulated");
    }

    // 9. Invalid Claude response (malformed JSON / contradicting buffer)
    private static void testInvalidClaudeResponse() {
        ClaudeClient badJsonClient = new ClaudeClient() {
            @Override public boolean isLiveConfigured() { return true; }
            @Override public String getConfiguredModel() { return "claude-test"; }
            @Override public String call(String s, String u) {
                if (s.contains("Connection Risk Analysis Agent")) {
                    // Contradicts Java's LOW risk / 45 min buffer!
                    return """
                        {"agent":"ConnectionRiskAnalysisAgent","riskLevel":"HIGH","availableBufferMinutes":2,
                         "bufferExceeded":false,"riskScore":95,"primaryReason":"wrong","contributingFactors":[],
                         "uncertaintyFactors":[],"explanation":"bad","thresholdDisclaimer":"d","confidence":"LOW"}
                        """;
                }
                return "NOT VALID JSON AT ALL {{{";
            }
        };
        TestHarness h = createHarness(badJsonClient, false);
        AuthContext user = h.auth.getDemoFallbackContext();
        Journey j = h.service.createJourney(user, Map.of(
            "firstTrainNumber", "12301",
            "connectingTrainNumber", "12952",
            "connectingStation", "NDLS",
            "firstTrainScheduledArrival", "08:00",
            "firstTrainEstimatedArrival", "08:10",
            "connectingTrainDeparture", "09:10",
            "transferTimeMinutes", 15
        ));
        Map<String, Object> result = h.service.analyzeJourney(user, j.getId(), null);
        Map<String, Object> agents = MiniJson.getObject(result, "agents");
        assertEq("DEMO_FALLBACK_API_ERROR", MiniJson.getString(agents, "overallMode"), "overallMode");
        Map<String, Object> a2 = MiniJson.getObject(agents, "connectionRisk");
        assertEq(false, MiniJson.getBoolean(a2, "valid"), "Agent 2 should flag invalid Claude response");
        assertEq("DEMO_FALLBACK_API_ERROR", MiniJson.getString(a2, "executionMode"), "Agent 2 mode");
    }

    // 10. Database failure (unit + HTTP 503)
    private static void testDatabaseFailure() throws Exception {
        TestHarness h = createHarness(demoClaude(), false);
        h.repo.setSimulatedOutage(true);

        boolean threw = false;
        try {
            h.service.listJourneys(h.auth.getDemoFallbackContext(), 10, null, null);
        } catch (RepositoryException e) {
            threw = true;
        }
        assertTrue(threw, "Expected RepositoryException during simulated DB outage");

        FogModeHttpServer server = new FogModeHttpServer(
            "127.0.0.1", 0, h.service, h.auth, h.repo, h.provider,
            new ClaudeConfig("", "demo", "", "2023-06-01", 5, 0, true),
            new RateLimiter(100), new IdempotencyStore(60), Path.of("frontend"),
            new StructuredLogger("test-http", true)
        );
        server.start();
        try {
            HttpClient client = HttpClient.newHttpClient();
            HttpResponse<String> res = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getPort() + "/api/journeys")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEq(503, res.statusCode(), "HTTP status on DB outage");
        } finally {
            server.stop();
        }
    }

    // 11. Duplicate requests via Idempotency-Key
    private static void testDuplicateRequests() throws Exception {
        TestHarness h = createHarness(demoClaude(), false);
        FogModeHttpServer server = new FogModeHttpServer(
            "127.0.0.1", 0, h.service, h.auth, h.repo, h.provider,
            new ClaudeConfig("", "demo", "", "2023-06-01", 5, 0, true),
            new RateLimiter(100), new IdempotencyStore(300), Path.of("frontend"),
            new StructuredLogger("test-http", true)
        );
        server.start();
        try {
            String body = """
                {"firstTrainNumber":"12301","connectingTrainNumber":"12952","connectingStation":"NDLS",
                 "firstTrainScheduledArrival":"08:00","firstTrainEstimatedArrival":"08:10",
                 "connectingTrainDeparture":"09:10","transferTimeMinutes":15}
                """;
            HttpClient client = HttpClient.newHttpClient();
            String url = "http://127.0.0.1:" + server.getPort() + "/api/journeys";

            HttpResponse<String> r1 = client.send(
                HttpRequest.newBuilder(URI.create(url))
                    .header("Content-Type", "application/json")
                    .header("Idempotency-Key", "dup-key-123")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString()
            );
            HttpResponse<String> r2 = client.send(
                HttpRequest.newBuilder(URI.create(url))
                    .header("Content-Type", "application/json")
                    .header("Idempotency-Key", "dup-key-123")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEq(201, r1.statusCode(), "first POST");
            assertEq(201, r2.statusCode(), "second POST");
            String id1 = MiniJson.getString(MiniJson.parseObject(r1.body()), "id");
            String id2 = MiniJson.getString(MiniJson.parseObject(r2.body()), "id");
            assertEq(id1, id2, "idempotent replay must return same journey ID");
            assertEq("true", r2.headers().firstValue("X-Idempotent-Replay").orElse(""), "replay header");
        } finally {
            server.stop();
        }
    }

    // 12. User access restrictions (cross-user isolation)
    private static void testUserAccessRestrictions() throws Exception {
        TestHarness h = createHarness(demoClaude(), true);
        AuthService.AuthResult alice = h.auth.register("alice@example.com", "StrongPass1!", "Alice");
        AuthService.AuthResult bob = h.auth.register("bob@example.com", "StrongPass2!", "Bob");

        Journey aliceJourney = h.service.createJourney(alice.user(), Map.of(
            "firstTrainNumber", "12301",
            "connectingTrainNumber", "12952",
            "connectingStation", "NDLS",
            "firstTrainScheduledArrival", "08:00",
            "firstTrainEstimatedArrival", "08:10",
            "connectingTrainDeparture", "09:10",
            "transferTimeMinutes", 15
        ));

        boolean deniedGet = false;
        try { h.service.getJourney(bob.user(), aliceJourney.getId()); } catch (SecurityException e) { deniedGet = true; }
        assertTrue(deniedGet, "Bob must not read Alice's journey");

        boolean deniedDel = false;
        try { h.service.deleteJourney(bob.user(), aliceJourney.getId()); } catch (SecurityException e) { deniedDel = true; }
        assertTrue(deniedDel, "Bob must not delete Alice's journey");

        FogModeHttpServer server = new FogModeHttpServer(
            "127.0.0.1", 0, h.service, h.auth, h.repo, h.provider,
            new ClaudeConfig("", "demo", "", "2023-06-01", 5, 0, true),
            new RateLimiter(100), new IdempotencyStore(60), Path.of("frontend"),
            new StructuredLogger("test-http", true)
        );
        server.start();
        try {
            HttpClient client = HttpClient.newHttpClient();
            HttpResponse<String> res = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getPort() + "/api/journeys/" + aliceJourney.getId()))
                    .header("Authorization", "Bearer " + bob.token())
                    .GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEq(403, res.statusCode(), "HTTP 403 expected when Bob accesses Alice's journey");
        } finally {
            server.stop();
        }
    }

    // 13. Overnight date rollover
    private static void testOvernightRollover() {
        DeterministicRiskEngine engine = new DeterministicRiskEngine(15);
        Journey j = new Journey();
        j.setId("jrn-night");
        j.setFirstTrainScheduledArrival("23:20");
        j.setFirstTrainEstimatedArrival("23:40");
        j.setConnectingTrainDeparture("00:30");
        j.setTransferTimeMinutes(15);
        j.setLastDataUpdated(Instant.now().toString());
        RiskAssessment ra = engine.assess(j, Instant.now());
        assertEq(35, ra.availableBufferMinutes(), "overnight buffer 23:40 -> 00:30 minus 15m");
        assertEq(RiskLevel.LOW, ra.riskLevel(), "riskLevel");
    }

    // 14. Cognito enforced auth returns 401 without token
    private static void testCognitoEnforcedAuth() throws Exception {
        TestHarness h = createHarness(demoClaude(), true);
        FogModeHttpServer server = new FogModeHttpServer(
            "127.0.0.1", 0, h.service, h.auth, h.repo, h.provider,
            new ClaudeConfig("", "demo", "", "2023-06-01", 5, 0, true),
            new RateLimiter(100), new IdempotencyStore(60), Path.of("frontend"),
            new StructuredLogger("test-http", true)
        );
        server.start();
        try {
            HttpClient client = HttpClient.newHttpClient();
            HttpResponse<String> res = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.getPort() + "/api/journeys")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            );
            assertEq(401, res.statusCode(), "HTTP 401 expected when Cognito enforced and no token");
        } finally {
            server.stop();
        }
    }

    // 15. Agent 3 rejects verifiedAlternativesUsed=true without supplied alternatives
    private static void testAgent3VerifiedAlternativesRule() {
        PassengerAssistantAgent agent = new PassengerAssistantAgent(demoClaude());
        Map<String, Object> forged = MiniJson.parseObject("""
            {"agent":"PassengerJourneyAssistant","headline":"Test","plainLanguageSummary":"Take train 99999",
             "recommendedNextSteps":["Board 99999"],"alternativeOptionsNote":"Invented train",
             "verifiedAlternativesUsed":true,"freshnessNotice":"ok","guaranteeDisclaimer":"none","urgencyLevel":"URGENT"}
            """);
        List<String> errs = agent.validateOutput(forged, false);
        assertTrue(!errs.isEmpty(), "Expected validation error when verifiedAlternativesUsed=true with no input alternatives");
    }

    // 16. Authorised API provider safety
    private static void testAuthorisedProviderSafety() {
        AuthorisedTrainApiProvider provider = new AuthorisedTrainApiProvider("", "", new TrainDataValidator(15));
        boolean threw = false;
        try {
            provider.fetchTrainStatus("12301", "NDLS", "08:00", "08:10", null);
        } catch (ProviderUnavailableException e) {
            threw = true;
        }
        assertTrue(threw, "Unconfigured authorised API provider must throw ProviderUnavailableException");
    }

    private static void assertEq(Object expected, Object actual, String field) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(field + ": expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void assertTrue(boolean cond, String message) {
        if (!cond) throw new AssertionError(message);
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    private record TestHarness(
        FogModeService service,
        LocalDynamoStyleRepository repo,
        AuthService auth,
        SimulatedTrainDataProvider provider,
        DeterministicRiskEngine riskEngine,
        AgentOrchestrator orchestrator,
        TrainDataValidator validator
    ) {}
}
