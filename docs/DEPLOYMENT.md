# FOG MODE – Installation & Deployment Guide

## 1. Local Quick Start (Requires Only JDK 21)

No Maven, Docker, or AWS credentials are needed to run and demonstrate FOG MODE locally:

```powershell
cd "c:\FSD PROJECT\FOG-MODE"
powershell -ExecutionPolicy Bypass -File .\backend\scripts\run-local.ps1
```

Open: **http://127.0.0.1:8080**

Demo login credentials (pre-seeded):
- **Email:** `demo@fogmode.in`
- **Password:** `FogMode@2026`

To run the automated test suite:
```powershell
powershell -ExecutionPolicy Bypass -File .\backend\scripts\run-tests.ps1
```

---

## 2. Enabling Real Anthropic Claude AI (Optional)

By default, when `ANTHROPIC_API_KEY` is unset, all three agents run explicitly in **DEMO MODE (Simulated)**.

To enable real Claude inference in the backend:
```powershell
$env:ANTHROPIC_API_KEY = "sk-ant-..."
$env:ANTHROPIC_MODEL = "claude-3-5-sonnet-latest"
powershell -ExecutionPolicy Bypass -File .\backend\scripts\run-local.ps1
```

> **Security:** Never place `ANTHROPIC_API_KEY` inside `frontend/` HTML, CSS, or JavaScript files.

---

## 3. Enabling LocalStack + DynamoDB Local (Optional)

Prerequisites: Docker Desktop (WSL2), LocalStack CLI, AWS CLI.

```powershell
localstack start -d
powershell -ExecutionPolicy Bypass -File .\infrastructure\localstack-init.ps1
```

---

## 4. Deploying to AWS with SAM

Prerequisites: Maven, AWS CLI (configured via `aws configure`), AWS SAM CLI.

```powershell
cd "c:\FSD PROJECT\FOG-MODE\infrastructure"
sam validate --template template.yaml
sam build --template template.yaml
sam deploy --guided
```

During `sam deploy --guided`, supply:
- `EnvironmentName`: `dev` or `prod`
- `AnthropicModel`: `claude-3-5-sonnet-latest` (or preferred model)
- `AnthropicApiKey`: Leave empty for DEMO mode or supply via Secrets Manager / SSM parameter
- `TrainDataProvider`: `SIMULATED` (or `AUTHORISED_API` once licensed vendor URL/key are mapped)
- `CognitoAuthEnforced`: `true`

---

## 5. Deploying Frontend to AWS Amplify Hosting

1. Connect your repository to AWS Amplify Hosting.
2. Amplify automatically detects `infrastructure/amplify.yml` (set app root to `frontend`).
3. Configure `FRONTEND_API_BASE_URL` or update `window.FOG_MODE_API_BASE` to the `ApiBaseUrl` output from `sam deploy`.
4. Wire Amazon Cognito Hosted UI / Amplify Auth using the `CognitoUserPoolId` and `CognitoClientId` outputs from `sam deploy`.
