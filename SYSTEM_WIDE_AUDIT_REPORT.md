# JobOS System-Wide Audit & Error-Handling Consistency Report

**Audit date:** 2026-11-17  
**Source of truth:** `/mnt/data/jobos-register-internal-error-fix.zip`, the latest JobOS source archive available in this conversation. The previous registration fixes were retained and audited; this package is built from that source, not from an assumed patch state.

## Executive result

The source had inconsistent error handling across MVC, Spring Security, frontend screens, and dependency integrations. The previous controller-level catch-all also classified database/Redis failures by searching exception message text, which is brittle, and it discarded useful `ResponseStatusException` reasons. The Spring Security filter chain did not share the controller error response contract. Several frontend pages independently parsed Axios errors or showed hard-coded generic messages. The backend Dockerfile explicitly skipped tests.

These source-level defects have been corrected in this package. Static consistency checks pass. **A full dependency-backed Java build, backend test run, frontend type-check/Vite build, Docker build, and live service integration test could not be run in this environment. This package is not represented as bug-free or production-certified.**

## Fixes applied

### 1. Unified backend error contract

`ErrorResponse` now includes a `correlationId` alongside `errorCode`, safe display `message`, `timestamp`, `path`, and `fieldErrors`.

`GlobalExceptionHandler` now:
- Preserves actionable, application-authored reasons from `ResponseStatusException` rather than replacing them with generic HTTP reason phrases.
- Returns field-level validation feedback for bean validation, binding errors, and constraint violations.
- Keeps malformed JSON and type-conversion failures as HTTP 400 without echoing submitted values or secrets.
- Maps duplicate/data-integrity conflicts to 409.
- Classifies database, Redis, email, object-storage, RabbitMQ, automation/network, Apify, and AI-provider failures using exception types/cause chains instead of fragile message substring checks.
- Maps provider timeouts to 504 and unavailable upstream services to 502/503 where appropriate.
- Keeps unknown programming/server failures as HTTP 500 with a safe user message and a correlation ID. The full exception stack trace is logged with the same correlation ID; internal details are not sent to the browser.
- Corrects several application error-code status mappings (for example, missing Copilot sessions return 404; missing prerequisites/consent return 428; disabled discovery sources return 409).

### 2. Security filter errors now use the same contract

Authentication and authorization failures occur before controller advice. `SecurityConfig` now provides JSON authentication-entry-point and access-denied responses with the same `ErrorResponse` shape and correlation ID. This closes the gap for expired/missing JWTs and role-protected routes.

### 3. Frontend error handling is centralized

`frontend/src/api/errors.ts` is now the shared parser. It:
- Prefers the backend's safe actionable message.
- Displays field-level validation errors.
- Shows the correlation/reference ID for unexpected server failures.
- Uses a page-specific fallback only for network/proxy failures or malformed responses that do not follow the API contract.

Authentication, reset/verification, resume upload/tailoring, Copilot, contact discovery, automation settings, account deletion, and CareerOS error states now use this helper instead of separate Axios parsing or hard-coded generic text. The Copilot failed status label is also made explicit.

### 4. Backend image builds no longer skip tests

The backend Dockerfile now runs `gradle test bootJar --no-daemon`; it no longer uses `-x test`. This makes the backend unit test suite part of the normal image build gate.

### 5. Registration fixes from the preceding audit retained

- `User.beastModeConfig` is initialized to an empty JSON object, matching the V1 `JSONB NOT NULL DEFAULT '{}'` database constraint.
- Email-delivery exceptions are caught inside the verification service's transactional boundary so a MailHog/SMTP outage does not mark the registration transaction rollback-only.

### 6. Repeatable audit checks expanded

`scripts/audit-static.py` now checks the presence of the shared error contract, correlation IDs, Security 401/403 handlers, and test execution in the backend image build. `docs/API_ERROR_CONTRACT.md` documents the contract and rules for future endpoints/components.

## Validation results

| Check | Result | Detail |
|---|---|---|
| Static audit script | PASS | 260 backend Java main-source files scanned; 50 frontend TS/TSX files scanned; 25 migrations; 7 JSON files; zero reported errors |
| API route/contract scan | PASS | 103 backend endpoints, 99 frontend calls, zero route/response contract problems |
| API response fields | PASS | Zero backend response fields ignored by frontend declared types |
| Unreferenced endpoint review | INFO | Four endpoints not detected in frontend calls; see below |
| Flyway sequence | PASS | V1 through V25, no gaps or duplicate versions |
| JPA table/migration scan | PASS | 26 entities with explicit `@Table`; all 26 table names found in migrations |
| TypeScript/TSX syntax transpilation | PASS | 57 files; zero syntax diagnostics |
| YAML parsing | PASS | All 8 YAML files parsed, including Compose `!reset` |
| JSON parsing | PASS | 7 JSON files parsed |
| Shell syntax | PASS | All 4 shell scripts pass `bash -n` |
| Python script compilation | PASS | `scripts` compile with `compileall` |
| NPM lock consistency | PASS | Frontend and automation direct dependency declarations match their lockfile roots |
| Java syntax scan | PARTIAL | `javac` emitted no syntax-like diagnostics, but could not resolve Spring/JPA/Lombok/JUnit dependencies |
| Backend Gradle compile/tests | NOT RUN | No Gradle executable or wrapper is present in this environment |
| Frontend full type-check/Vite build | BLOCKED | `tsc -b` was attempted but cannot resolve React/Axios/etc. because `node_modules` is absent; Vite production build was not run |
| Automation dependency-backed build | NOT RUN | `node_modules` is absent |
| Docker Compose validation/build | NOT RUN | Docker CLI/daemon is unavailable |
| PostgreSQL/Flyway runtime validation | NOT RUN | No PostgreSQL/Docker runtime available |
| Redis/RabbitMQ/MinIO/MailHog/Ollama/automation integration | NOT RUN | Live dependencies are unavailable in this environment |
| Browser workflow/E2E tests | NOT RUN | Playwright runtime/dependencies are unavailable |

### Four endpoints not detected in frontend calls

- `POST /api/auth/refresh` is called through the raw Axios client in `frontend/src/api/client.ts`, so the static endpoint scanner does not count it as an `apiClient` call.
- `GET /api/track/pixel/{trackingPixelId}.png` is intended for external email tracking clients.
- `DELETE /api/discovery/sources/{sourceId}` is currently not wired to a frontend call.
- `GET /api/career-os/plans` is currently not wired to a frontend call (the UI fetches individual plans/overview instead).

The last two are unused UI/API surface, not proven runtime defects. They should either be wired to UI or explicitly documented as reserved endpoints.

## Important limits and next verification on the Windows machine

The absence of Gradle and Docker here means the most important integration checks remain open. Run from the extracted project root in PowerShell:

```powershell
python scripts/audit-static.py
docker compose config --quiet
docker compose build core-api frontend automation
```

Then start the stack:

```powershell
docker compose up -d
docker compose ps -a
docker compose logs --tail=200 core-api
```

Verify error behavior manually:
1. Register with an already-used email → 409 `EMAIL_ALREADY_REGISTERED`.
2. Submit malformed JSON → 400 `BAD_REQUEST`.
3. Call a protected endpoint without a token → 401 `UNAUTHORIZED` in the common JSON shape.
4. Call an admin endpoint as a non-admin → 403 `FORBIDDEN` in the common JSON shape.
5. Temporarily stop Redis/PostgreSQL in a disposable local environment and confirm dependency errors are classified without leaking internals.
6. Cause an unexpected test-only server exception and confirm the browser receives a correlation ID while the matching stack trace is logged server-side.

Do not delete Docker volumes or run `docker compose down -v` for these tests. Preserve the existing `.env`, especially `JWT_SECRET` and `JOBOS_ENCRYPTION_KEY`; the archive excludes `.env` for security and includes `.env.example`.
