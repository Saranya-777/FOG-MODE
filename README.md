# FOG MODE — Smart Train Connection Risk Alert System

> **Your connection. Our intelligence.**

[![Live Demo](https://img.shields.io/badge/Live%20Demo-Vercel-000000?logo=vercel)](https://fogmode-zeta.vercel.app/)
[![Java 21](https://img.shields.io/badge/Java-21%20LTS-orange?logo=openjdk)](https://aws.amazon.com/corretto/)
[![AWS SAM](https://img.shields.io/badge/AWS-SAM%20%7C%20Lambda%20%7C%20DynamoDB-232F3E?logo=amazonaws)](https://aws.amazon.com/serverless/sam/)
[![Claude AI](https://img.shields.io/badge/AI-3--Agent%20Claude%20Architecture-7C3AED)](#5-three-claude-ai-agents)
[![Tests](https://img.shields.io/badge/Automated%20Tests-16%2F16%20Passing-10B981)](#7-technologies-used)
[![Demo Mode](https://img.shields.io/badge/Mode-DEMO%20Ready%20(No%20API%20Key)-4F46E5)](#10-demo-mode-instructions)

**Live Deployment:** [https://fogmode-zeta.vercel.app/](https://fogmode-zeta.vercel.app/)

---

## 1. Project Title & Introduction

**FOG MODE** is an intelligent, cloud-native train connection risk alert platform designed to help multi-train passengers anticipate missed connections during fog-induced delays. It combines a **deterministic Java 21 connection buffer engine** with **three independent Claude-powered AI agents** behind a responsive, railway-themed web interface backed by an **AWS SAM serverless architecture**.

---

## 2. Problem Statement

Winter fog and cascading corridor delays routinely disrupt multi-leg railway journeys. Passengers often discover too late that their connecting train window has collapsed—because raw arrival times alone don't account for **station transfer time**, **data staleness**, or **uncertainty**. Worse, unverified or fabricated "AI guesses" can actively mislead travellers into missing connections or rebooking unnecessarily.

---

## 3. Project Objectives

- Compute exact, auditable connection buffer times **deterministically in Java 21** before any AI explanation runs.
- Clearly classify connection risk using transparent thresholds (`LOW`, `MODERATE`, `HIGH`, negative/exceeded window, and `INDETERMINATE`).
- Never invent missing train timings, names, platforms, or alternative train availability.
- Provide calm, plain-language passenger guidance through three modular Claude-powered AI agents.
- Clearly distinguish **DEMO (Simulated)** mode from **REAL Claude AI** and **AUTHORISED API** telemetry.
- Offer an AWS-ready serverless backend (Lambda, API Gateway, DynamoDB, Cognito, S3, Amplify) alongside a zero-dependency local runtime.

---

## 4. Key Features

- **Railway-Themed Landing Page** — Atmospheric foggy railway hero (`Never Miss Your Next Connection.`), animated train-on-track SVG route, original local railway visual gallery, *Explore How It Works* flow, and multi-column footer.
- **Active Connection Spotlight Dashboard** — Displays first train, connecting train, estimated arrival, connecting departure, station transfer time, remaining connection buffer, risk badge (`LOW` / `MODERATE` / `HIGH`), last-updated timestamp, live countdown timer, and an animated railway route connecting both trains.
- **One-Click Sample Journey & Demo Presets** — Load realistic simulated fog-delay, stale-data, negative-buffer, or missing-ETA scenarios instantly.
- **Deterministic Buffer Engine (Java 21):**
  ```
  Available Buffer = Connecting Train Departure - (First Train Estimated Arrival + Transfer Time)
  ```
  - **LOW Risk:** `30 minutes` or more
  - **MODERATE Risk:** `10–29 minutes`
  - **HIGH Risk:** `below 10 minutes`
  - **Exceeded Window (Negative):** `< 0 minutes`
  - **INDETERMINATE:** missing or invalid timing inputs  
  *(These are project-defined demo thresholds, not official railway standards.)*
- **Full Journey Lifecycle & History** — Create, inspect, analyze, export JSON reports, acknowledge alerts, filter by risk level, search, paginate via cursor, and delete journeys.
- **Resilience & Security Guardrails** — Idempotency-Key duplicate request protection, sliding-window rate limiting, PBKDF2 + HMAC-SHA256 local demo sessions, cross-user ownership checks (`403`), structured JSON logs with secret redaction, and graceful loading/error states + toast notifications.
- **Local Visual Assets with Fallbacks** — All 4 railway images are stored locally under `frontend/assets/images/` with meaningful `alt` text and automatic fallback handling.

---

## 5. Three Claude AI Agents

| Agent | Role & Responsibilities | Strict Integrity Rule |
| --- | --- | --- |
| **Agent 1: Train Intelligence Agent** (`agents/train-intelligence/`) | Validates train numbers & stations, calculates delays, verifies ETA consistency, and detects stale or missing fields. | Never invents missing train names, ETAs, or platforms. |
| **Agent 2: Connection Risk Analysis Agent** (`agents/connection-risk/`) | Reviews deterministic Java buffer math, explains connection risk, and surfaces uncertainty factors. | Schema validation rejects any AI output contradicting Java's `riskLevel` or `availableBufferMinutes`. |
| **Agent 3: Passenger Journey Assistant** (`agents/passenger-assistant/`) | Translates technical findings into calm, practical next steps in simple language. | Never guarantees a connection; suggests alternatives **only** if verified schedule data is supplied. |

All three agents include separate system prompts (`prompt.md`), strict JSON schemas (`schema.json`), timeouts, retry limits, and transparent `DEMO_SIMULATED` / `DEMO_FALLBACK_API_ERROR` / `REAL_CLAUDE` execution flags.

---

## 6. System Architecture Diagram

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

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) and [docs/API.md](docs/API.md) for the single-table DynamoDB schema, REST contract, and scalability roadmap.

---

## 7. Technologies Used

- **Backend:** Java 21 (JDK 21 / Amazon Corretto compatible), custom zero-dependency RFC 8259 JSON parser, JDK `HttpServer` local runtime, AWS Lambda + API Gateway handlers (`backend/lambda/pom.xml`)
- **Cloud & Infrastructure:** AWS SAM (`infrastructure/template.yaml`), Amazon DynamoDB, Amazon Cognito, Amazon S3, AWS Amplify Hosting (`infrastructure/amplify.yml`), LocalStack (`infrastructure/localstack-init.ps1`)
- **AI Layer:** Three modular Claude-powered AI agents calling the Anthropic Messages API (`ANTHROPIC_API_KEY` server-side only)
- **Frontend:** Vanilla HTML5, CSS3, ES6+ JavaScript, inline animated SVG railway routes, locally stored optimized JPG assets
- **Testing:** Custom Java 21 automated suite (`tests/FogModeTestSuite.java`) — **16 / 16 passing** (safe, moderate, high, negative buffer, invalid train, missing info, stale data, Claude unavailable, invalid Claude JSON, DB failure `503`, idempotency, cross-user `403`, overnight rollover, Cognito fail-closed `401`, Agent 3 verified-alternatives invariant, unconfigured API provider safety)

---

## 8. Installation Instructions

### Prerequisites
- **Required for local execution:** Java JDK 21 (e.g., Amazon Corretto 21 or Oracle JDK 21) and Git
- **Optional for AWS cloud deployment & emulation:** Apache Maven, AWS CLI v2, AWS SAM CLI, Docker Desktop (WSL2), LocalStack CLI (see [docs/ENVIRONMENT_REPORT.md](docs/ENVIRONMENT_REPORT.md) for `winget` commands)

### Clone
```bash
git clone https://github.com/Saranya-777/FOG-MODE.git
cd FOG-MODE
```

---

## 9. How to Run Locally

Start the zero-dependency Java 21 backend and static frontend together (PowerShell):

```powershell
powershell -ExecutionPolicy Bypass -File .\backend\scripts\run-local.ps1 -Port 8085
```

Then open **http://127.0.0.1:8085** in your browser.

To run all 16 automated backend & API tests:

```powershell
powershell -ExecutionPolicy Bypass -File .\backend\scripts\run-tests.ps1
```

> **Note:** On machines with Maven installed, the AWS Lambda shaded JAR can also be built from `backend/lambda/` with `mvn clean package`. Local development works directly via JDK 21 (`javac`/`java`) without needing Maven.

> **Cloud Live Demo (Vercel + Render / Railway):** Live frontend deployed at [https://fogmode-zeta.vercel.app/](https://fogmode-zeta.vercel.app/). See [docs/DEPLOYMENT_VERCEL_RENDER.md](docs/DEPLOYMENT_VERCEL_RENDER.md) to pair the **Vercel** frontend (`vercel.json`) with the **Java 21 (Amazon Corretto)** Docker backend on **Render** (`Dockerfile`, `render.yaml`) or **Railway**.

---

## 10. DEMO Mode Instructions

FOG MODE runs completely out of the box without any external API keys or AWS credentials:

- **Pre-seeded demo account:** `demo@fogmode.in` / `FogMode@2026`
- **AI Status:** Displays **`DEMO MODE (Simulated)`** across the landing page, topbar, sidebar, analysis view, and agent cards.
- **Train Data:** Displays **`SIMULATED DATA`** (`SIMULATED_DEMO` provider). Sample journeys are pre-seeded automatically for safe (`+45m`), moderate (`+18m`), high (`+7m`), and exceeded/negative (`-20m`) connections.
- **Sample Journey Button:** Click **`✦ Sample Journey`** inside the dashboard to generate and analyze a fresh simulated journey end to end.

---

## 11. Claude API Configuration

Copy `.env.example` to `.env` (never commit `.env`!) or export server-side environment variables before launching the backend:

```powershell
$env:ANTHROPIC_API_KEY = "sk-ant-your-key-here"
$env:ANTHROPIC_MODEL = "claude-3-5-sonnet-latest"
powershell -ExecutionPolicy Bypass -File .\backend\scripts\run-local.ps1 -Port 8085
```

- Keys are read strictly in Java backend code (`ClaudeConfig.java`) and **never exposed** to frontend HTML/CSS/JS or logs (`StructuredLogger.java` redacts sensitive keys).
- If the Claude API times out, returns HTTP errors, or outputs invalid/contradictory JSON, FOG MODE transparently falls back to **`DEMO_FALLBACK_API_ERROR`**.

---

## 12. Screenshots

| Landing Hero & Animated Route | Railway Visual Gallery |
| --- | --- |
| ![FOG MODE Landing Hero](docs/screenshots/landing-hero.png) | ![FOG MODE Visual Gallery](docs/screenshots/landing-gallery.png) |

| Active Connection Spotlight Dashboard | Connection Risk Analysis & Timeline |
| --- | --- |
| ![FOG MODE Dashboard Spotlight](docs/screenshots/dashboard-spotlight.png) | ![FOG MODE Risk Analysis](docs/screenshots/risk-analysis.png) |

| Three Independent AI Agents (Demo Mode) | Journey History & Filters |
| --- | --- |
| ![FOG MODE AI Agents](docs/screenshots/ai-agents.png) | ![FOG MODE Journey History](docs/screenshots/journey-history.png) |

| Responsive Mobile View (`390×844`) |
| --- |
| ![FOG MODE Mobile Dashboard](docs/screenshots/mobile-dashboard.png) |

---

## 13. Current Limitations

- **Live Railway Telemetry Not Connected:** Uses `SIMULATED_DEMO` data by default. Live ingestion requires a licensed railway status API vendor (`TRAIN_API_BASE_URL` / `TRAIN_API_KEY`) and vendor JSON schema mapping in `AuthorisedTrainApiProvider.java` (no unofficial scraping or invented endpoints).
- **Local Auth vs Production Cognito:** Local runtime uses signed PBKDF2 + HMAC-SHA256 demo session tokens (`DEMO_LOCAL_SESSION`). Amazon Cognito User Pool JWT enforcement is implemented in `infrastructure/template.yaml` and `FogModeLambdaHandler.java`, awaiting cloud deployment.
- **No Cloud Load Test Executed:** Architecture is designed to scale horizontally toward large event traffic (stateless Lambdas, DynamoDB on-demand, pagination, throttling, idempotency), but no 25,000-concurrent-user load test has been executed locally.
- **Local Maven/SAM Tooling:** Automated tests ran via JDK 21 scripts (`16/16` passing); `mvn clean package` and `sam deploy` require installing Maven, AWS CLI, and AWS SAM CLI.

---

## 14. Future Enhancements

- Connect an authorised, licensed real-time train-running-status provider with shared ElastiCache/DynamoDB DAX telemetry caching.
- Deploy full stack to AWS (`sam build && sam deploy --guided`), enable Cognito Hosted UI in the frontend, and configure AWS Amplify Hosting.
- Add Amazon SQS + EventBridge scheduled polling for proactive push/SMS/email alerts (Amazon SNS / SES) as fog delays worsen.
- Add station-specific platform transfer time estimates from verified railway station metadata.
- Enable AWS Lambda SnapStart for Java 21 to minimize cold-start latency.
- Run automated k6/Locust load tests against the deployed AWS stage to benchmark concurrency.

---

## Project Structure

```text
FOG-MODE/
├── agents/                  # 3 Claude AI agent prompts, JSON schemas & Java services
├── backend/                 # Java 21 core engine, HTTP server, scripts & Lambda module
├── docs/                    # Architecture, API, Deployment, Env Report & screenshots/
├── frontend/                # HTML/CSS/JS SPA + local assets/images/
├── infrastructure/          # AWS SAM template.yaml, LocalStack init & amplify.yml
├── tests/                   # Automated Java 21 test suite (16 scenarios)
├── .env.example             # Placeholder environment config (no secrets)
├── .gitignore
└── README.md
```
