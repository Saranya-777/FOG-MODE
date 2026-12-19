# FOG MODE – REST API Reference

**Local Base URL:** `http://127.0.0.1:8080/api` (also mounted without `/api` for API Gateway parity)  
**Production Base URL:** `https://<api-id>.execute-api.<region>.amazonaws.com/<stage>`

---

## Authentication

- **Local Development (`COGNITO_AUTH_ENFORCED=false`):** Supports PBKDF2 + HMAC-SHA256 signed session tokens via `/api/auth/register` and `/api/auth/login`. Clearly flagged as `DEMO_LOCAL_SESSION`. When no `Authorization` header is passed in local dev, requests fall back to the seeded demo account (`demo@fogmode.in`).
- **Production (`COGNITO_AUTH_ENFORCED=true`):** API Gateway enforces Amazon Cognito User Pool JWT authorizer (`Authorization: Bearer <id_token>`). Unauthenticated calls return `401 Unauthorized`.

---

## Core Required Endpoints

| Method | Path | Description | Key Headers / Query |
| --- | --- | --- | --- |
| `POST` | `/journeys` | Create a new connecting journey | `Idempotency-Key` (optional) |
| `GET` | `/journeys` | List user's journeys (cursor paginated) | `?limit=20&cursor=...&risk=ALL|LOW|MODERATE|HIGH|NEGATIVE|INDETERMINATE` |
| `GET` | `/journeys/{id}` | Retrieve a single journey (owner-only) | — |
| `DELETE` | `/journeys/{id}` | Delete a journey & its alerts (owner-only) | — |
| `POST` | `/journeys/{id}/analyze` | Run deterministic risk engine + all 3 AI agents | Optional timing overrides or `verifiedAlternatives` |
| `GET` | `/journeys/{id}/alerts` | List alert history for a journey | — |

## Supporting Application Endpoints

| Method | Path | Description |
| --- | --- | --- |
| `GET` | `/health` | Health status, AI mode, storage backend, auth mode |
| `GET` | `/config/public` | Non-secret runtime metadata & thresholds |
| `GET` | `/presets` | Presentation demo journey presets |
| `GET` | `/agents/status` | Live status & schema metadata for all 3 AI agents |
| `GET` | `/dashboard/summary` | Aggregated KPI counts & recent journeys |
| `POST` | `/journeys/{id}/alerts/{alertId}/ack` | Acknowledge an alert |
| `GET` | `/journeys/{id}/export` | Download JSON report (simulates S3 export) |
| `GET` / `PUT` | `/settings` | Load or update user preferences |
| `POST` | `/auth/register` | Register local demo account |
| `POST` | `/auth/login` | Sign in to local demo account |
| `POST` | `/auth/logout` | Revoke session token |
| `GET` | `/auth/me` | Current authenticated user context |

---

## Example: `POST /journeys`

```json
{
  "firstTrainNumber": "12627",
  "connectingTrainNumber": "12259",
  "connectingStation": "Agra Cantt (AGC) [Demo]",
  "firstTrainScheduledArrival": "14:00",
  "firstTrainEstimatedArrival": "14:48",
  "connectingTrainDeparture": "15:10",
  "transferTimeMinutes": 15
}
```

## Example: Error Response

```json
{
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Journey validation failed",
    "details": ["Invalid first train number 'XX'. Use 4–8 alphanumeric characters (e.g., 12301)."],
    "correlationId": "a1b2c3d4",
    "timestamp": "2026-12-19T09:30:00Z"
  }
}
```
