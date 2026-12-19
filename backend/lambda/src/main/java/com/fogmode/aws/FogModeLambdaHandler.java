package com.fogmode.aws;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyRequestEvent;
import com.amazonaws.services.lambda.runtime.events.APIGatewayProxyResponseEvent;
import com.fogmode.agents.AgentOrchestrator;
import com.fogmode.agents.AnthropicClaudeClient;
import com.fogmode.agents.ClaudeClient;
import com.fogmode.agents.ClaudeConfig;
import com.fogmode.agents.ConnectionRiskAgent;
import com.fogmode.agents.PassengerAssistantAgent;
import com.fogmode.agents.TrainIntelligenceAgent;
import com.fogmode.json.MiniJson;
import com.fogmode.logging.StructuredLogger;
import com.fogmode.model.AlertRecord;
import com.fogmode.model.Journey;
import com.fogmode.model.PageResult;
import com.fogmode.provider.AuthorisedTrainApiProvider;
import com.fogmode.provider.SimulatedTrainDataProvider;
import com.fogmode.provider.TrainDataProvider;
import com.fogmode.provider.TrainDataValidator;
import com.fogmode.risk.DeterministicRiskEngine;
import com.fogmode.security.AuthContext;
import com.fogmode.security.AuthService;
import com.fogmode.service.FogModeService;
import com.fogmode.store.IdempotencyStore;
import com.fogmode.store.RepositoryException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * AWS Lambda handler wired to Amazon API Gateway proxy integration.
 * Extracts verified Amazon Cognito JWT `sub` / `email` claims from API Gateway authorizer context
 * (never trusting client-supplied userId headers) and routes all 6 core FOG MODE endpoints:
 *   POST   /journeys
 *   GET    /journeys
 *   GET    /journeys/{id}
 *   DELETE /journeys/{id}
 *   POST   /journeys/{id}/analyze
 *   GET    /journeys/{id}/alerts
 */
public class FogModeLambdaHandler implements RequestHandler<APIGatewayProxyRequestEvent, APIGatewayProxyResponseEvent> {

    private final FogModeService service;
    private final IdempotencyStore idempotencyStore;
    private final boolean cognitoEnforced;
    private final StructuredLogger logger = new StructuredLogger("fog-mode-lambda");

    public FogModeLambdaHandler() {
        String table = env("DYNAMODB_TABLE_NAME", "fog-mode-table");
        String region = env("AWS_REGION", "ap-south-1");
        String endpoint = env("DYNAMODB_ENDPOINT_URL", "");
        int staleMin = Integer.parseInt(env("TRAIN_DATA_STALE_MINUTES", "15"));
        this.cognitoEnforced = "true".equalsIgnoreCase(env("COGNITO_AUTH_ENFORCED", "true"));

        DynamoDbJourneyRepository repo = new DynamoDbJourneyRepository(table, region, endpoint);
        TrainDataValidator validator = new TrainDataValidator(staleMin);
        TrainDataProvider provider = "AUTHORISED_API".equalsIgnoreCase(env("TRAIN_DATA_PROVIDER", "SIMULATED"))
            ? new AuthorisedTrainApiProvider(env("TRAIN_API_BASE_URL", ""), env("TRAIN_API_KEY", ""), validator)
            : new SimulatedTrainDataProvider(validator);
        ClaudeConfig claudeConfig = ClaudeConfig.fromEnv();
        ClaudeClient claudeClient = new AnthropicClaudeClient(claudeConfig);
        AgentOrchestrator orchestrator = new AgentOrchestrator(
            new TrainIntelligenceAgent(claudeClient, validator),
            new ConnectionRiskAgent(claudeClient),
            new PassengerAssistantAgent(claudeClient),
            claudeClient
        );
        AuthService authService = new AuthService(cognitoEnforced);
        this.service = new FogModeService(
            repo, provider, validator, new DeterministicRiskEngine(staleMin), orchestrator, authService, logger
        );
        this.idempotencyStore = new IdempotencyStore(600);
    }

    @Override
    public APIGatewayProxyResponseEvent handleRequest(APIGatewayProxyRequestEvent event, Context context) {
        String method = event.getHttpMethod() == null ? "GET" : event.getHttpMethod().toUpperCase();
        String path = event.getPath() == null ? "/" : event.getPath();
        Map<String, String> pathParams = event.getPathParameters() == null ? Map.of() : event.getPathParameters();
        Map<String, String> query = event.getQueryStringParameters() == null ? Map.of() : event.getQueryStringParameters();
        Map<String, String> headers = event.getHeaders() == null ? Map.of() : event.getHeaders();

        try {
            AuthContext user = extractCognitoUser(event);
            if (user == null) {
                return jsonResponse(401, Map.of("error", Map.of("code", "UNAUTHORIZED", "message", "Valid Cognito JWT claim required.")));
            }

            if ("POST".equals(method) && "/journeys".equals(path)) {
                String idemKey = headerIgnoreCase(headers, "Idempotency-Key");
                Optional<IdempotencyStore.CachedResponse> cached = idempotencyStore.get(user.userId(), idemKey);
                if (cached.isPresent()) {
                    return rawResponse(cached.get().statusCode(), cached.get().jsonBody());
                }
                Map<String, Object> body = MiniJson.parseObject(event.getBody());
                Journey created = service.createJourney(user, body);
                String out = MiniJson.stringify(created.toMap());
                idempotencyStore.put(user.userId(), idemKey, 201, out);
                return rawResponse(201, out);
            }

            if ("GET".equals(method) && "/journeys".equals(path)) {
                int limit = parseInt(query.get("limit"), 20);
                PageResult<Journey> page = service.listJourneys(user, limit, query.get("cursor"), query.get("risk"));
                return jsonResponse(200, page.toMap(page.items().stream().map(Journey::toMap).toList()));
            }

            String id = pathParams.get("id");
            if (id != null && !id.isBlank()) {
                if ("GET".equals(method) && path.endsWith("/alerts")) {
                    List<AlertRecord> alerts = service.getAlerts(user, id);
                    return jsonResponse(200, Map.of("journeyId", id, "items", alerts.stream().map(AlertRecord::toMap).toList()));
                }
                if ("POST".equals(method) && path.endsWith("/analyze")) {
                    Map<String, Object> body = (event.getBody() == null || event.getBody().isBlank())
                        ? MiniJson.object() : MiniJson.parseObject(event.getBody());
                    return jsonResponse(200, service.analyzeJourney(user, id, body));
                }
                if ("GET".equals(method)) {
                    return jsonResponse(200, service.getJourney(user, id).toMap());
                }
                if ("DELETE".equals(method)) {
                    service.deleteJourney(user, id);
                    return jsonResponse(200, Map.of("deleted", true, "id", id));
                }
            }

            return jsonResponse(404, Map.of("error", Map.of("code", "NOT_FOUND", "message", "Route not found.")));
        } catch (FogModeService.ValidationException e) {
            return jsonResponse(400, Map.of("error", Map.of("code", "VALIDATION_ERROR", "message", e.getMessage(), "details", e.getDetails())));
        } catch (FogModeService.NotFoundException e) {
            return jsonResponse(404, Map.of("error", Map.of("code", "NOT_FOUND", "message", e.getMessage())));
        } catch (SecurityException e) {
            return jsonResponse(403, Map.of("error", Map.of("code", "FORBIDDEN", "message", e.getMessage())));
        } catch (RepositoryException e) {
            return jsonResponse(503, Map.of("error", Map.of("code", "DATABASE_UNAVAILABLE", "message", e.getMessage())));
        } catch (Exception e) {
            logger.error("lambda_error", Map.of("message", String.valueOf(e.getMessage())));
            return jsonResponse(500, Map.of("error", Map.of("code", "INTERNAL_ERROR", "message", "Unexpected server error.")));
        }
    }

    @SuppressWarnings("unchecked")
    private AuthContext extractCognitoUser(APIGatewayProxyRequestEvent event) {
        if (event.getRequestContext() != null && event.getRequestContext().getAuthorizer() != null) {
            Object claimsObj = event.getRequestContext().getAuthorizer().get("claims");
            if (claimsObj instanceof Map<?, ?> claimsRaw) {
                Map<String, Object> claims = (Map<String, Object>) claimsRaw;
                String sub = MiniJson.getString(claims, "sub");
                String email = MiniJson.getString(claims, "email");
                String name = MiniJson.getString(claims, "name");
                if (sub != null && !sub.isBlank()) {
                    return new AuthContext(sub, email == null ? "" : email, name == null ? email : name, "COGNITO_JWT");
                }
            }
        }
        if (cognitoEnforced) {
            return null;
        }
        return new AuthContext(AuthService.DEMO_USER_ID, AuthService.DEMO_EMAIL, "Demo User (Local SAM)", "DEMO_LOCAL_SESSION");
    }

    private APIGatewayProxyResponseEvent jsonResponse(int status, Object payload) {
        return rawResponse(status, MiniJson.stringify(payload));
    }

    private APIGatewayProxyResponseEvent rawResponse(int status, String body) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Type", "application/json; charset=utf-8");
        headers.put("Access-Control-Allow-Origin", "*");
        headers.put("Access-Control-Allow-Methods", "GET,POST,DELETE,OPTIONS");
        headers.put("Access-Control-Allow-Headers", "Content-Type,Authorization,Idempotency-Key");
        headers.put("X-Content-Type-Options", "nosniff");
        return new APIGatewayProxyResponseEvent()
            .withStatusCode(status)
            .withHeaders(headers)
            .withBody(body);
    }

    private String headerIgnoreCase(Map<String, String> headers, String key) {
        for (Map.Entry<String, String> e : headers.entrySet()) {
            if (e.getKey() != null && e.getKey().equalsIgnoreCase(key)) return e.getValue();
        }
        return null;
    }

    private int parseInt(String val, int def) {
        try { return val == null ? def : Integer.parseInt(val); } catch (Exception ignored) { return def; }
    }

    private static String env(String key, String def) {
        String val = System.getenv(key);
        return (val == null || val.isBlank()) ? def : val.trim();
    }
}
