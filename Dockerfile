# ==============================================================================
# FOG MODE - Java 21 (Amazon Corretto) Container Image
# Supports Render, Railway, Fly.io, and any Docker runtime.
# Zero external Maven dependencies required for local HTTP server mode.
# ==============================================================================

FROM amazoncorretto:21-alpine AS builder
WORKDIR /build

COPY backend/src /build/backend/src
COPY agents/src /build/agents/src

RUN mkdir -p /build/classes \
    && find /build/backend/src /build/agents/src -name "*.java" > /build/sources.txt \
    && javac --release 21 -encoding UTF-8 -d /build/classes @/build/sources.txt

FROM amazoncorretto:21-alpine AS runtime
WORKDIR /app

# Run as non-root user for container security
RUN addgroup -S fogmode && adduser -S fogmode -G fogmode \
    && mkdir -p /app/data \
    && chown -R fogmode:fogmode /app

COPY --from=builder /build/classes /app/classes
COPY frontend /app/frontend

ENV FOG_MODE_HOST=0.0.0.0 \
    FOG_MODE_PORT=8080 \
    FOG_MODE_DATA_DIR=/app/data \
    FOG_MODE_FRONTEND_DIR=/app/frontend \
    TRAIN_DATA_PROVIDER=SIMULATED \
    COGNITO_AUTH_ENFORCED=false

USER fogmode
EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD wget -qO- "http://127.0.0.1:${PORT:-8080}/api/health" > /dev/null || exit 1

CMD ["java", "-cp", "/app/classes", "com.fogmode.server.FogModeMain"]
