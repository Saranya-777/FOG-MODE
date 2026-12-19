# FOG MODE – System Architecture

**Tagline:** *Your connection. Our intelligence.*

FOG MODE monitors a passenger's first train, computes deterministic transfer buffer risk in Java 21, and coordinates three independent Claude-powered AI agents to deliver clear, honest passenger guidance during fog-induced delays.

---

## 1. High-Level Architecture

```mermaid
flowchart LR
    U["Passenger Browser / Mobile"] --> AMP["AWS Amplify Hosting (HTML/CSS/JS)"]
    AMP --> COG["Amazon Cognito (User Pool & JWT)"]
    AMP --> APIG["Amazon API Gateway (REST + Throttling)"]
    APIG --> LAM["AWS Lambda (Java 21)"]
    LAM --> DDB["Amazon DynamoDB (Single-Table PK/SK)"]
    LAM --> S3["Amazon S3 (Report Exports)"]
    LAM --> PROV["Train Data Provider Interface"]
    PROV --> SIM["Simulated Provider (DEMO)"]
    PROV --> AUTH["Authorised Railway API Adapter"]
    LAM --> RISK["DeterministicRiskEngine (Java 21)"]
    LAM --> A1["Agent 1: Train Intelligence"]
    A1 --> A2["Agent 2: Connection Risk Analysis"]
    A2 --> A3["Agent 3: Passenger Journey Assistant"]
    A1 -.-> CL["Anthropic Claude API / Demo Fallback"]
    A2 -.-> CL
    A3 -.-> CL
```

---

## 2. Deterministic Risk Calculation (Source of Truth)

All buffer math is executed deterministically in `DeterministicRiskEngine.java`:

```
Available Buffer = Connecting Train Departure - (First Train Estimated Arrival + Transfer Time)
```

Project-defined demo thresholds (**not official railway standards**):
- **LOW:** `>= 30` minutes
- **MODERATE:** `10–29` minutes
- **HIGH:** `0–9` minutes
- **HIGH (Buffer Exceeded / Negative):** `< 0` minutes
- **INDETERMINATE:** Missing or invalid timing inputs (never fabricated)

AI agents **explain** this calculation and surface uncertainty; validation rules reject any Claude output whose `riskLevel` or `availableBufferMinutes` contradicts Java's result.

---

## 3. DynamoDB Single-Table Schema

| Entity | Partition Key (`PK`) | Sort Key (`SK`) |
| --- | --- | --- |
| Journey Record | `JOURNEY#<journeyId>` | `META` |
| User Journey Index | `USER#<userId>` | `JOURNEY#<createdAt>#<journeyId>` |
| Risk Assessment History | `JOURNEY#<journeyId>` | `ASSESSMENT#<timestamp>` |
| Alert Record | `JOURNEY#<journeyId>` | `ALERT#<timestamp>#<alertId>` |
| Train Status Update | `TRAIN#<trainNumber>` | `UPDATE#<timestamp>` |
| User Settings | `USER#<userId>` | `SETTINGS` |

This single-table design eliminates cross-table scans and enables O(log n) `Query` access per user or journey with cursor-based pagination.

---

## 4. Scalability Roadmap for 25,000 Users

> **Honest note:** No live load test against 25,000 concurrent users has been executed in this local environment. Below is the architectural design that supports horizontal scaling toward 25,000 participants after cloud load testing (e.g., k6 / Artillery / Locust):

1. **Stateless Compute:** `FogModeLambdaHandler` and `FogModeService` hold no mutable user session state; Lambda scales horizontally per incoming request.
2. **DynamoDB On-Demand (`PAY_PER_REQUEST`):** Automatically adapts read/write capacity without shard hot-spotting because partition keys are scoped by `USER#<id>` and `JOURNEY#<id>`.
3. **Cursor Pagination:** `GET /journeys?limit=20&cursor=...` bounds payload size and read capacity units.
4. **API Gateway Throttling & Sliding-Window Limiter:** Configured at 1,000 req/s steady / 2,000 burst in `infrastructure/template.yaml`, complemented by the Java `RateLimiter` locally.
5. **Duplicate Request Protection:** `Idempotency-Key` header prevents duplicate journey writes during mobile network retries.
6. **AI Cost & Timeout Guardrails:** Strict HTTP timeouts (`15s`), capped retries (`1`), deterministic pre-calculation, and graceful fallback when Claude is unavailable or rate-limited.
7. **Structured JSON Logs & Correlation IDs:** Every request emits redacted JSON logs compatible with CloudWatch Logs Insights.
8. **Future Optimization for Heavy Live Bursts:** Introduce Amazon SQS + asynchronous worker Lambda for background polling, Amazon ElastiCache/DynamoDB DAX for shared train telemetry fan-out (so 1,000 passengers on train `12301` trigger only 1 upstream fetch per TTL window), and AWS Lambda SnapStart for Java 21 cold-start reduction.
