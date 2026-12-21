package com.fogmode.server;

import com.fogmode.agents.AgentOrchestrator;
import com.fogmode.agents.AnthropicClaudeClient;
import com.fogmode.agents.ClaudeClient;
import com.fogmode.agents.ClaudeConfig;
import com.fogmode.agents.ConnectionRiskAgent;
import com.fogmode.agents.PassengerAssistantAgent;
import com.fogmode.agents.TrainIntelligenceAgent;
import com.fogmode.logging.StructuredLogger;
import com.fogmode.provider.AuthorisedTrainApiProvider;
import com.fogmode.provider.SimulatedTrainDataProvider;
import com.fogmode.provider.TrainDataProvider;
import com.fogmode.provider.TrainDataValidator;
import com.fogmode.risk.DeterministicRiskEngine;
import com.fogmode.security.AuthService;
import com.fogmode.security.RateLimiter;
import com.fogmode.service.FogModeService;
import com.fogmode.store.IdempotencyStore;
import com.fogmode.store.LocalDynamoStyleRepository;
import java.nio.file.Path;
import java.util.Map;

/**
 * Entry point for running FOG MODE locally with JDK 21 (zero external dependencies required).
 */
public class FogModeMain {

    public static void main(String[] args) throws Exception {
        String cloudPort = env("PORT", "");
        String host = env("FOG_MODE_HOST", cloudPort.isEmpty() ? "127.0.0.1" : "0.0.0.0");
        int port = parseInt(!cloudPort.isEmpty() ? cloudPort : env("FOG_MODE_PORT", "8080"), 8080);
        int staleMin = parseInt(env("TRAIN_DATA_STALE_MINUTES", "15"), 15);
        int rateLimit = parseInt(env("RATE_LIMIT_REQUESTS_PER_MINUTE", "120"), 120);
        long idemTtl = parseLong(env("IDEMPOTENCY_TTL_SECONDS", "600"), 600);
        boolean cognitoEnforced = "true".equalsIgnoreCase(env("COGNITO_AUTH_ENFORCED", "false"));
        String providerMode = env("TRAIN_DATA_PROVIDER", "SIMULATED");

        Path dataDir = Path.of(env("FOG_MODE_DATA_DIR", "backend/data")).toAbsolutePath().normalize();
        Path frontendDir = Path.of(env("FOG_MODE_FRONTEND_DIR", "frontend")).toAbsolutePath().normalize();

        StructuredLogger logger = new StructuredLogger("fog-mode-server");
        ClaudeConfig claudeConfig = ClaudeConfig.fromEnv();
        ClaudeClient claudeClient = new AnthropicClaudeClient(claudeConfig);
        TrainDataValidator validator = new TrainDataValidator(staleMin);

        TrainDataProvider provider = "AUTHORISED_API".equalsIgnoreCase(providerMode)
            ? new AuthorisedTrainApiProvider(env("TRAIN_API_BASE_URL", ""), env("TRAIN_API_KEY", ""), validator)
            : new SimulatedTrainDataProvider(validator);

        DeterministicRiskEngine riskEngine = new DeterministicRiskEngine(staleMin);
        AgentOrchestrator orchestrator = new AgentOrchestrator(
            new TrainIntelligenceAgent(claudeClient, validator),
            new ConnectionRiskAgent(claudeClient),
            new PassengerAssistantAgent(claudeClient),
            claudeClient
        );

        LocalDynamoStyleRepository repository = new LocalDynamoStyleRepository(dataDir);
        AuthService authService = new AuthService(cognitoEnforced);
        FogModeService service = new FogModeService(
            repository, provider, validator, riskEngine, orchestrator, authService, logger
        );

        // Seed realistic demo journeys for live demonstration if store is empty
        service.seedDemoDataIfEmpty(authService.getDemoFallbackContext());

        FogModeHttpServer server = new FogModeHttpServer(
            host, port, service, authService, repository, provider, claudeConfig,
            new RateLimiter(rateLimit), new IdempotencyStore(idemTtl), frontendDir, logger
        );
        server.start();

        String url = "http://" + host + ":" + port;
        logger.info("server_started", Map.of(
            "url", url,
            "aiMode", claudeConfig.hasCredentials() ? "REAL_CLAUDE" : "DEMO_SIMULATED",
            "dataProvider", provider.getProviderName(),
            "storage", repository.getBackendName(),
            "frontendDir", frontendDir.toString()
        ));
        System.out.println("============================================================");
        System.out.println("  FOG MODE – Smart Train Connection Risk Alert System");
        System.out.println("  URL:           " + url);
        System.out.println("  AI Mode:       " + (claudeConfig.hasCredentials() ? "REAL CLAUDE (" + claudeConfig.model() + ")" : "DEMO MODE (Simulated)"));
        System.out.println("  Train Data:    " + provider.getProviderName());
        System.out.println("  Auth Mode:     " + (cognitoEnforced ? "COGNITO_JWT" : "DEMO_LOCAL_SESSION"));
        System.out.println("  Demo Account:  demo@fogmode.in / FogMode@2026");
        System.out.println("============================================================");

        // Block main thread cleanly until terminated
        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
        Thread.currentThread().join();
    }

    private static String env(String key, String def) {
        String val = System.getenv(key);
        return (val == null || val.isBlank()) ? def : val.trim();
    }

    private static int parseInt(String val, int def) {
        try { return Integer.parseInt(val); } catch (Exception ignored) { return def; }
    }

    private static long parseLong(String val, long def) {
        try { return Long.parseLong(val); } catch (Exception ignored) { return def; }
    }
}
