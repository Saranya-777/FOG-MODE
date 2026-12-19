package com.fogmode.server;

import com.fogmode.agents.ClaudeConfig;
import com.fogmode.json.MiniJson;
import com.fogmode.logging.StructuredLogger;
import com.fogmode.model.AlertRecord;
import com.fogmode.model.Journey;
import com.fogmode.model.PageResult;
import com.fogmode.provider.TrainDataProvider;
import com.fogmode.risk.DeterministicRiskEngine;
import com.fogmode.security.AuthContext;
import com.fogmode.security.AuthService;
import com.fogmode.security.RateLimiter;
import com.fogmode.service.FogModeService;
import com.fogmode.store.IdempotencyStore;
import com.fogmode.store.JourneyRepository;
import com.fogmode.store.RepositoryException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;

/**
 * Local API Gateway + static frontend server using JDK 21 HttpServer.
 * Mirrors all AWS API Gateway REST endpoints under both /api/* and /* so local dev matches SAM deployment.
 */
public class FogModeHttpServer {

    private final HttpServer server;
    private final FogModeService service;
    private final AuthService authService;
    private final JourneyRepository repository;
    private final TrainDataProvider provider;
    private final ClaudeConfig claudeConfig;
    private final RateLimiter rateLimiter;
    private final IdempotencyStore idempotencyStore;
    private final Path frontendDir;
    private final StructuredLogger logger;

    public FogModeHttpServer(
        String host,
        int port,
        FogModeService service,
        AuthService authService,
        JourneyRepository repository,
        TrainDataProvider provider,
        ClaudeConfig claudeConfig,
        RateLimiter rateLimiter,
        IdempotencyStore idempotencyStore,
        Path frontendDir,
        StructuredLogger logger
    ) throws IOException {
        this.service = service;
        this.authService = authService;
        this.repository = repository;
        this.provider = provider;
        this.claudeConfig = claudeConfig;
        this.rateLimiter = rateLimiter;
        this.idempotencyStore = idempotencyStore;
        this.frontendDir = frontendDir;
        this.logger = logger;

        this.server = HttpServer.create(new InetSocketAddress(host, port), 0);
        this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        this.server.createContext("/", this::handle);
    }

    public void start() {
        server.start();
    }

    public void stop() {
        server.stop(0);
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String correlationId = Optional.ofNullable(exchange.getRequestHeaders().getFirst("X-Correlation-Id"))
            .orElse(UUID.randomUUID().toString().substring(0, 8));
        exchange.getResponseHeaders().set("X-Correlation-Id", correlationId);
        applySecurityHeaders(exchange);

        String method = exchange.getRequestMethod().toUpperCase();
        String rawPath = exchange.getRequestURI().getPath();

        if ("OPTIONS".equals(method)) {
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
            return;
        }

        // Route API calls vs static frontend assets
        if (isApiPath(rawPath)) {
            handleApi(exchange, method, rawPath, correlationId);
        } else {
            handleStatic(exchange, method, rawPath);
        }
    }

    private boolean isApiPath(String path) {
        return path.startsWith("/api/")
            || path.equals("/api")
            || path.equals("/journeys")
            || path.startsWith("/journeys/")
            || path.equals("/health");
    }

    private void handleApi(HttpExchange ex, String method, String rawPath, String correlationId) throws IOException {
        String clientIp = ex.getRemoteAddress() != null && ex.getRemoteAddress().getAddress() != null
            ? ex.getRemoteAddress().getAddress().getHostAddress() : "local";

        if (!rateLimiter.allow(clientIp)) {
            ex.getResponseHeaders().set("Retry-After", "60");
            sendJson(ex, 429, errorPayload("RATE_LIMITED", "Too many requests. Please slow down.", null, correlationId));
            return;
        }

        // Normalize /api prefix so both /api/journeys and /journeys work identically
        String path = rawPath.startsWith("/api") ? rawPath.substring(4) : rawPath;
        if (path.isEmpty()) path = "/";
        if (path.length() > 1 && path.endsWith("/")) path = path.substring(0, path.length() - 1);

        Map<String, String> query = parseQuery(ex.getRequestURI().getRawQuery());

        try {
            // Public health & config routes
            if ("GET".equals(method) && "/health".equals(path)) {
                Map<String, Object> m = MiniJson.object();
                m.put("status", repository.isHealthy() ? "UP" : "DEGRADED");
                m.put("service", "FOG MODE");
                m.put("timestamp", Instant.now().toString());
                m.put("storage", repository.getBackendName());
                m.put("aiMode", claudeConfig.hasCredentials() ? "REAL_CLAUDE" : "DEMO_SIMULATED");
                m.put("dataProvider", provider.getProviderName());
                m.put("authMode", authService.isCognitoEnforced() ? "COGNITO_JWT" : "DEMO_LOCAL_SESSION");
                sendJson(ex, repository.isHealthy() ? 200 : 503, m);
                return;
            }

            if ("GET".equals(method) && "/config/public".equals(path)) {
                Map<String, Object> m = MiniJson.object();
                m.put("appName", "FOG MODE");
                m.put("tagline", "Your connection. Our intelligence.");
                m.put("aiMode", claudeConfig.hasCredentials() ? "REAL_CLAUDE" : "DEMO_SIMULATED");
                m.put("aiModel", claudeConfig.hasCredentials() ? claudeConfig.model() : "demo-rule-engine");
                m.put("aiLive", claudeConfig.hasCredentials());
                m.put("dataProvider", provider.getProviderName());
                m.put("dataSimulated", provider.isSimulated());
                m.put("authMode", authService.isCognitoEnforced() ? "COGNITO_JWT" : "DEMO_LOCAL_SESSION");
                m.put("cognitoEnforced", authService.isCognitoEnforced());
                m.put("thresholds", Map.of(
                    "lowMinMinutes", DeterministicRiskEngine.LOW_RISK_MIN_BUFFER,
                    "moderateMinMinutes", DeterministicRiskEngine.MODERATE_RISK_MIN_BUFFER,
                    "disclaimer", DeterministicRiskEngine.THRESHOLD_DISCLAIMER
                ));
                sendJson(ex, 200, m);
                return;
            }

            // Auth routes
            if ("POST".equals(method) && "/auth/register".equals(path)) {
                Map<String, Object> body = readJsonBody(ex);
                AuthService.AuthResult result = authService.register(
                    MiniJson.getString(body, "email"),
                    MiniJson.getString(body, "password"),
                    MiniJson.getString(body, "displayName")
                );
                Map<String, Object> resp = MiniJson.object();
                resp.put("token", result.token());
                resp.put("user", result.user().toMap());
                sendJson(ex, 201, resp);
                return;
            }

            if ("POST".equals(method) && "/auth/login".equals(path)) {
                Map<String, Object> body = readJsonBody(ex);
                AuthService.AuthResult result = authService.login(
                    MiniJson.getString(body, "email"),
                    MiniJson.getString(body, "password")
                );
                Map<String, Object> resp = MiniJson.object();
                resp.put("token", result.token());
                resp.put("user", result.user().toMap());
                sendJson(ex, 200, resp);
                return;
            }

            if ("POST".equals(method) && "/auth/logout".equals(path)) {
                String authHeader = ex.getRequestHeaders().getFirst("Authorization");
                if (authHeader != null && authHeader.startsWith("Bearer ")) {
                    authService.logout(authHeader.substring(7));
                }
                sendJson(ex, 200, Map.of("status", "logged_out"));
                return;
            }

            if ("GET".equals(method) && "/presets".equals(path)) {
                sendJson(ex, 200, Map.of("presets", service.getPresets(), "simulated", provider.isSimulated()));
                return;
            }

            if ("GET".equals(method) && "/agents/status".equals(path)) {
                Map<String, Object> resp = MiniJson.object();
                resp.put("aiMode", claudeConfig.hasCredentials() ? "REAL_CLAUDE" : "DEMO_SIMULATED");
                resp.put("aiLive", claudeConfig.hasCredentials());
                resp.put("configuredModel", claudeConfig.hasCredentials() ? claudeConfig.model() : "demo-rule-engine");
                resp.put("agents", service.getAgentsStatus());
                sendJson(ex, 200, resp);
                return;
            }

            // Authenticated routes (fail-closed when Cognito enforced; local demo fallback when header absent in local mode)
            AuthContext user = resolveAuthContext(ex);
            if (user == null) {
                sendJson(ex, 401, errorPayload("UNAUTHORIZED", "Authentication required. Please sign in.", null, correlationId));
                return;
            }

            if ("GET".equals(method) && "/auth/me".equals(path)) {
                sendJson(ex, 200, Map.of("user", user.toMap()));
                return;
            }

            if ("GET".equals(method) && "/dashboard/summary".equals(path)) {
                sendJson(ex, 200, service.getDashboardSummary(user));
                return;
            }

            if ("GET".equals(method) && "/settings".equals(path)) {
                sendJson(ex, 200, service.getSettings(user));
                return;
            }

            if ("PUT".equals(method) && "/settings".equals(path)) {
                Map<String, Object> body = readJsonBody(ex);
                sendJson(ex, 200, service.updateSettings(user, body));
                return;
            }

            // Journeys collection
            if ("POST".equals(method) && "/journeys".equals(path)) {
                String idemKey = ex.getRequestHeaders().getFirst("Idempotency-Key");
                Optional<IdempotencyStore.CachedResponse> cached = idempotencyStore.get(user.userId(), idemKey);
                if (cached.isPresent()) {
                    ex.getResponseHeaders().set("X-Idempotent-Replay", "true");
                    sendRawJson(ex, cached.get().statusCode(), cached.get().jsonBody());
                    return;
                }
                Map<String, Object> body = readJsonBody(ex);
                Journey created = service.createJourney(user, body);
                String json = MiniJson.stringify(created.toMap());
                idempotencyStore.put(user.userId(), idemKey, 201, json);
                sendRawJson(ex, 201, json);
                return;
            }

            if ("GET".equals(method) && "/journeys".equals(path)) {
                int limit = parseIntSafe(query.get("limit"), 20);
                String cursor = query.get("cursor");
                String riskFilter = query.get("risk");
                PageResult<Journey> page = service.listJourneys(user, limit, cursor, riskFilter);
                List<Map<String, Object>> items = page.items().stream().map(Journey::toMap).toList();
                sendJson(ex, 200, page.toMap(items));
                return;
            }

            // Journey item routes: /journeys/{id}[/...]
            if (path.startsWith("/journeys/")) {
                String rest = path.substring("/journeys/".length());
                String[] parts = rest.split("/");
                String journeyId = parts[0];

                if (parts.length == 1) {
                    if ("GET".equals(method)) {
                        Journey j = service.getJourney(user, journeyId);
                        sendJson(ex, 200, j.toMap());
                        return;
                    }
                    if ("DELETE".equals(method)) {
                        service.deleteJourney(user, journeyId);
                        sendJson(ex, 200, Map.of("deleted", true, "id", journeyId));
                        return;
                    }
                } else if (parts.length == 2) {
                    if ("POST".equals(method) && "analyze".equals(parts[1])) {
                        Map<String, Object> body = readOptionalJsonBody(ex);
                        Map<String, Object> analysis = service.analyzeJourney(user, journeyId, body);
                        sendJson(ex, 200, analysis);
                        return;
                    }
                    if ("GET".equals(method) && "alerts".equals(parts[1])) {
                        List<AlertRecord> alerts = service.getAlerts(user, journeyId);
                        sendJson(ex, 200, Map.of(
                            "journeyId", journeyId,
                            "items", alerts.stream().map(AlertRecord::toMap).toList(),
                            "count", alerts.size()
                        ));
                        return;
                    }
                    if ("GET".equals(method) && "export".equals(parts[1])) {
                        Map<String, Object> report = service.exportJourneyReport(user, journeyId);
                        ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"fog-mode-" + journeyId + ".json\"");
                        sendJson(ex, 200, report);
                        return;
                    }
                } else if (parts.length == 4 && "POST".equals(method) && "alerts".equals(parts[1]) && "ack".equals(parts[3])) {
                    AlertRecord updated = service.acknowledgeAlert(user, journeyId, parts[2]);
                    sendJson(ex, 200, updated.toMap());
                    return;
                }
            }

            sendJson(ex, 404, errorPayload("NOT_FOUND", "Endpoint not found: " + method + " " + rawPath, null, correlationId));
        } catch (FogModeService.ValidationException e) {
            sendJson(ex, 400, errorPayload("VALIDATION_ERROR", e.getMessage(), e.getDetails(), correlationId));
        } catch (IllegalArgumentException e) {
            sendJson(ex, 400, errorPayload("BAD_REQUEST", e.getMessage(), null, correlationId));
        } catch (FogModeService.NotFoundException e) {
            sendJson(ex, 404, errorPayload("NOT_FOUND", e.getMessage(), null, correlationId));
        } catch (SecurityException e) {
            sendJson(ex, 403, errorPayload("FORBIDDEN", e.getMessage(), null, correlationId));
        } catch (RepositoryException e) {
            logger.error("repository_error", Map.of("correlationId", correlationId, "message", e.getMessage()));
            sendJson(ex, 503, errorPayload("DATABASE_UNAVAILABLE", e.getMessage(), null, correlationId));
        } catch (MiniJson.JsonException e) {
            sendJson(ex, 400, errorPayload("INVALID_JSON", e.getMessage(), null, correlationId));
        } catch (Exception e) {
            logger.error("unhandled_error", Map.of("correlationId", correlationId, "message", String.valueOf(e.getMessage())));
            sendJson(ex, 500, errorPayload("INTERNAL_ERROR", "An unexpected server error occurred.", null, correlationId));
        }
    }

    private AuthContext resolveAuthContext(HttpExchange ex) {
        String authHeader = ex.getRequestHeaders().getFirst("Authorization");
        if (authHeader != null && !authHeader.isBlank()) {
            return authService.authenticate(authHeader).orElse(null);
        }
        // Fail closed when Cognito enforcement is enabled
        if (authService.isCognitoEnforced()) {
            return null;
        }
        // Explicit local demo mode fallback so Swagger/curl/initial dashboard works out of the box
        ex.getResponseHeaders().set("X-Auth-Mode", "DEMO_LOCAL_SESSION");
        return authService.getDemoFallbackContext();
    }

    private void handleStatic(HttpExchange ex, String method, String rawPath) throws IOException {
        if (!"GET".equals(method) && !"HEAD".equals(method)) {
            ex.sendResponseHeaders(405, -1);
            ex.close();
            return;
        }
        String rel = "/".equals(rawPath) ? "index.html" : rawPath.substring(1);
        Path target = frontendDir.resolve(rel).normalize();
        if (!target.startsWith(frontendDir)) {
            ex.sendResponseHeaders(403, -1);
            ex.close();
            return;
        }
        if (!Files.exists(target) || Files.isDirectory(target)) {
            // SPA fallback for client-side routes
            target = frontendDir.resolve("index.html");
        }
        if (!Files.exists(target)) {
            ex.sendResponseHeaders(404, -1);
            ex.close();
            return;
        }
        byte[] bytes = Files.readAllBytes(target);
        String ct = contentTypeFor(target.getFileName().toString());
        ex.getResponseHeaders().set("Content-Type", ct);
        if (ct.startsWith("image/")) {
            ex.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
        } else {
            ex.getResponseHeaders().set("Cache-Control", "no-cache");
        }
        ex.sendResponseHeaders(200, "HEAD".equals(method) ? -1 : bytes.length);
        if (!"HEAD".equals(method)) {
            try (OutputStream os = ex.getResponseBody()) {
                os.write(bytes);
            }
        }
        ex.close();
    }

    private void applySecurityHeaders(HttpExchange ex) {
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.getResponseHeaders().set("X-Frame-Options", "DENY");
        ex.getResponseHeaders().set("Referrer-Policy", "strict-origin-when-cross-origin");
        ex.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        ex.getResponseHeaders().set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        ex.getResponseHeaders().set("Access-Control-Allow-Headers", "Content-Type, Authorization, Idempotency-Key, X-Correlation-Id");
    }

    private Map<String, Object> readJsonBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            String raw = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            if (raw.isBlank()) throw new IllegalArgumentException("Request body cannot be empty.");
            if (raw.length() > 131_072) throw new IllegalArgumentException("Request body exceeds 128 KB limit.");
            return MiniJson.parseObject(raw);
        }
    }

    private Map<String, Object> readOptionalJsonBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            String raw = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            if (raw.isBlank()) return MiniJson.object();
            return MiniJson.parseObject(raw);
        }
    }

    private void sendJson(HttpExchange ex, int status, Object payload) throws IOException {
        sendRawJson(ex, status, MiniJson.stringify(payload));
    }

    private void sendRawJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
        ex.close();
    }

    private Map<String, Object> errorPayload(String code, String message, List<String> details, String correlationId) {
        Map<String, Object> err = MiniJson.object();
        err.put("code", code);
        err.put("message", message);
        if (details != null && !details.isEmpty()) err.put("details", details);
        err.put("correlationId", correlationId);
        err.put("timestamp", Instant.now().toString());
        return Map.of("error", err);
    }

    private Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> map = new HashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) return map;
        for (String pair : rawQuery.split("&")) {
            int idx = pair.indexOf('=');
            if (idx > 0) {
                String k = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8);
                map.put(k, v);
            }
        }
        return map;
    }

    private int parseIntSafe(String val, int def) {
        if (val == null || val.isBlank()) return def;
        try {
            return Integer.parseInt(val.trim());
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    private String contentTypeFor(String name) {
        String lower = name.toLowerCase();
        if (lower.endsWith(".html")) return "text/html; charset=utf-8";
        if (lower.endsWith(".css")) return "text/css; charset=utf-8";
        if (lower.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (lower.endsWith(".json")) return "application/json; charset=utf-8";
        if (lower.endsWith(".svg")) return "image/svg+xml";
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".webp")) return "image/webp";
        if (lower.endsWith(".ico")) return "image/x-icon";
        return "application/octet-stream";
    }
}
