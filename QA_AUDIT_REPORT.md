# JobOS v1.2 — Source QA Audit

## What was corrected

1. **Build-stopping Java error:** `ResumeTailorAgentListener` called `message.messageId()` even though `TailorAndApplyMessage` exposes `taskId()`. The listener now calls `message.taskId()`.
2. **Career task recovery race:** the recovery scheduler previously treated every `RUNNING` task as an AI worker. Human-started tasks could be reset after ten minutes. V25 adds an `execution_token`; only worker-owned leases are recovered.
3. **Stale worker overwrite race:** each AI execution now claims a unique lease token. Success/failure updates are conditional on that token, so a timed-out worker cannot overwrite a newer attempt or a user action.
4. **Duplicate manual START:** a task already in `RUNNING` cannot be started again through the action endpoint.
5. **API contract hygiene:** recruiter-reply controller now declares its actual `List<RecruiterReply>` response; frontend type includes the entity's returned fields. Automation-preferences updates no longer send server-owned `updatedAt`.
6. **Input robustness:** task action handling returns a validation error for null/missing actions instead of throwing a null-pointer exception.
7. **Agent catalog consistency:** discovery coordinator and opportunity scout are both represented in the catalog.

## Checks completed in this environment

| Check | Result |
|---|---|
| Java parser across backend source | PASS — 260 files, zero syntax diagnostics |
| TypeScript/TSX transpilation | PASS — 57 files, zero syntax diagnostics |
| YAML parsing | PASS — 8 files |
| JSON parsing | PASS — 7 files |
| Flyway version sequence | PASS — V1 through V25, no gaps or duplicates |
| Frontend/automation lockfile declarations | PASS — package manifests match lockfiles |
| API contract checker | PASS — zero request/response contract problems |
| JavaScript syntax check | PASS |
| Shell syntax check | PASS |
| Python source compilation | PASS |
| ZIP integrity | PASS |

## Checks that could not be completed

This environment has no Docker or Gradle executable, no Gradle wrapper in the project, no PostgreSQL server, and no network access to download dependencies. The frontend's `node_modules` are absent and the npm cache does not contain all locked packages. Therefore these checks remain **unverified**:

- `gradle bootJar` / full Java type compilation and annotation processing
- `gradle test` (42 existing backend test files)
- `npm ci && npm run build` (dependency-backed TypeScript type checking and Vite production build)
- automation service `npm ci && npm run build`
- Flyway V1–V25 against a clean PostgreSQL database and an existing database upgraded from V24
- full Docker Compose build/startup
- authenticated API and local Ollama end-to-end tests

A source archive cannot honestly be called bugless until those environment-dependent checks pass. This package fixes the identified defect and the additional statically detectable issues above, but is still a development candidate pending the unverified checks.

## Run these checks on the Windows development machine

From PowerShell, inside the extracted `jobos` folder:

```powershell
docker compose config --quiet
docker compose build core-api frontend automation
```

If the build succeeds:

```powershell
docker compose up -d
docker compose ps
docker compose logs --tail=200 core-api
```

For local dependency-backed tests, with JDK 21 + Gradle 8.9 installed:

```powershell
cd backend/core-api
gradle clean test bootJar
cd ../../frontend
npm ci
npm run build
cd ../automation
npm ci
npm run build
```

Do not delete existing Docker volumes or run `docker compose down -v` unless you intentionally want to erase the local database and stored files.
