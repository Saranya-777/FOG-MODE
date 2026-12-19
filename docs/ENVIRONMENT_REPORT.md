# FOG MODE – Development Environment Report

**Generated:** 2026-12-19  
**Operating System:** Windows 11 (user-reported; WMI/CIM query restricted inside sandbox)  
**Workspace:** `c:\FSD PROJECT\FOG-MODE`

---

## 1. Disk Space

| Drive | Type | Total | Free |
| --- | --- | --- | --- |
| `C:\` | Fixed | 263.04 GB | **108.98 GB** |
| `D:\` | Fixed | 212.03 GB | **211.80 GB** |

Sufficient disk space is available on both drives for JDK, Maven, AWS CLI, SAM CLI, Docker/WSL2, and LocalStack.

---

## 2. Tool Inspection Summary

| # | Required Tool | Status | Detected Version / Location | Notes / Action |
| --- | --- | --- | --- | --- |
| 1 | Google Antigravity | ✅ Installed | Active IDE environment | Ready |
| 2 | Amazon Corretto JDK 21 | ⚠️ Compatible JDK 21 Installed | Oracle JDK `21.0.12` (`C:\Program Files\Java\jdk-21.0.12`) | Compatible Java 21 LTS already installed; **not reinstalled**. `JAVA_HOME` is unset in shell — local scripts reference JDK 21 directly. Optional Corretto install command below. |
| 3 | Node.js LTS & npm | ✅ Installed | Node `v24.19.0`, npm `11.17.0` (`C:\Program Files\nodejs\`) | Compatible; **not reinstalled**. |
| 4 | Git | ✅ Installed | `git version 2.55.0.windows.3` (`C:\Program Files\Git\cmd\git.exe`) | Compatible; **not reinstalled**. |
| 5 | AWS SAM CLI | ❌ Missing | Not found | Needed only for SAM packaging/local Lambda emulation & AWS deploy. |
| 6 | AWS CLI | ❌ Missing | Not found | Needed only for AWS account deployment & S3/DynamoDB CLI ops. |
| 7 | Finch Container Runtime | ❌ Missing | Not found | Note: Finch natively targets macOS/Linux; on Windows 11 use Docker Desktop (with WSL2) or Finch inside WSL2. |
| 8 | LocalStack | ❌ Missing | Not found | Requires container runtime (Docker/WSL2) for local AWS emulation. |
| 9 | Maven | ❌ Missing | Not found (`.m2/.lemminx-maven` cache folder only) | Needed for building the AWS Lambda shaded JAR via `backend/lambda/pom.xml`. Local build/test/run uses pure JDK 21 `javac`/`java` scripts with zero external dependencies. |
| 10 | Postman (optional) | ❌ Missing | Not found | Optional. Built-in automated API tests & browser UI cover verification. |

> **Python note:** Only the WindowsApps Microsoft Store stub was found on `PATH`. `C:\Users\saran\AppData\Local\Programs\Python\Python314` exists as a folder but `python.exe` was not present there. Python is not required to run FOG MODE locally.

---

## 3. Official Installation Commands (Manual Approval Required)

Do **not** install these automatically without elevated/user approval. All sources below are official vendor channels or `winget` manifests:

```powershell
# Optional: Amazon Corretto JDK 21 (only if you want Corretto in addition to Oracle JDK 21.0.12)
# Official: https://aws.amazon.com/corretto/
winget install --id Amazon.Corretto.21.JDK -e

# Recommended: Apache Maven
# Official: https://maven.apache.org/download.cgi
winget install --id Apache.Maven -e

# AWS CLI v2
# Official: https://aws.amazon.com/cli/
winget install --id Amazon.AWSCLI -e

# AWS SAM CLI
# Official: https://docs.aws.amazon.com/serverless-application-model/latest/developerguide/install-sam-cli.html
winget install --id Amazon.SAM-CLI -e

# Container Runtime for Windows 11 (Docker Desktop for LocalStack/SAM local)
# Official Finch note: https://runfinch.com/ (macOS/Linux native; WSL2 on Windows)
# Official Docker Desktop: https://www.docker.com/products/docker-desktop/
winget install --id Docker.DockerDesktop -e

# LocalStack CLI
# Official: https://docs.localstack.cloud/getting-started/installation/
winget install --id LocalStack.CLI -e

# Optional: Postman
# Official: https://www.postman.com/downloads/
winget install --id Postman.Postman -e
```

After installing Maven/AWS CLI/SAM CLI, set `JAVA_HOME`:
```powershell
[System.Environment]::SetEnvironmentVariable("JAVA_HOME", "C:\Program Files\Java\jdk-21.0.12", "User")
```

Verify installations in a new terminal:
```powershell
java -version
javac -version
mvn -version
node -v
npm -v
git --version
aws --version
sam --version
docker --version
localstack --version
```

---

## 4. Local Execution Without Missing Tools

Because JDK 21 (`21.0.12`) is already installed, FOG MODE includes:
- A **zero-dependency Java 21 local runtime** (`backend/scripts/run-local.ps1` / `run-tests.ps1`) implementing the full REST API, deterministic risk engine, three modular Claude AI agents (with real Anthropic API + explicit DEMO mode), persistent local DynamoDB-schema repository, idempotency, rate limiting, structured logging, and automated tests.
- A complete **AWS SAM template** (`infrastructure/template.yaml`), **LocalStack bootstrap script** (`infrastructure/localstack-init.ps1`), and **AWS Lambda/DynamoDB SDK v2 Maven module** (`backend/lambda/pom.xml`) ready for `sam build && sam deploy --guided` once Maven, AWS CLI, and SAM CLI are installed.
