# Runtime Validation Report

**Generated**: 2026-11-18T20:36:30+05:30  
**Target**: `D:\Projects\Python\jobos-system-wide-audit-fixed\jobos`

## Summary

| Step | Status | Exit Code | Details |
|---|---|---:|---|
| Startup | PASS | 0 | `docker compose up --build -d`; API health `UP`, frontend HTTP 200, automation health `ok`; core services healthy |
| Backend integration/unit suite | PASS | 0 | Docker Gradle 8.9/JDK 21 build; 40 JUnit suites, 300 tests, 0 failures, 0 errors, 0 skipped |
| Frontend | PASS | 0 | `npm ci`; `npm run build` (TypeScript + Vite); production build completed |
| Automation | PASS | 0 | `npm ci`; TypeScript build and E2E JavaScript syntax checks completed |
| API contract/static audit | PASS | 0 | 106 backend endpoints, 102 frontend calls, 0 contract problems; 27 migrations and 0 static-audit errors |
| Docker Compose | PASS | 0 | Compose config valid; images rebuilt; services running |
| Browser E2E | PASS | 0 | Three Playwright scripts against the Docker Compose stack; PostgreSQL persistence asserted |
| Shared authenticated shell | PASS | 0 | Protected routes use one layout; primary navigation and notifications were asserted after registration |
| Route-level code splitting | PASS | 0 | Frontend build produced independent lazy chunks; initial JavaScript chunk is 371.54 kB |
| Docker/Gradle rerun after latest changes | BLOCKED | 1 | Docker Desktop reported `Docker Desktop is unable to start`; no Gradle executable or wrapper is available locally |
| Dependency audit | WARN | 0 | Frontend production dependencies: 0 advisories; full frontend dependency tree: 19 advisories (6 moderate, 13 high); automation: 0 |

## Environment

- Docker: AVAILABLE — `docker info` succeeded; Docker 24.18.0
- Node.js: AVAILABLE — v24.18.0
- Playwright: AVAILABLE — `npx playwright install --with-deps chromium` succeeded
- Infra tier: PRIMARY (Docker Compose, PostgreSQL, Redis, RabbitMQ, MinIO, Ollama)
- Browser tier: PRIMARY (Playwright Chromium)
- Applied schema: Flyway V27 (`success=true`)
- Test data: unique email/title values per run; E2E SQL checks verified saved/application/job state before teardown. Teardown removed all generated test users; final count was 0.

## Browser Journeys

1. **Catalog and account isolation** — register two users; create ten jobs; confirm unscored jobs appear; search, sort, paginate; verify the second user cannot see the first user's jobs; save/unsave; create and update an application; verify dashboard totals, Jobs and Applications pages after refresh, authorization failure without a token, and PostgreSQL read-back.
2. **Application tracking** — register; persist a job; create an application tied to that job; update stage; verify application API, dashboard analytics, browser tracker, unauthenticated rejection, and the persisted job relationship/status.
3. **Saved jobs** — register; persist a job; save and filter it; verify the Jobs UI; unsave; verify the API, database and refreshed page; verify unauthenticated rejection.

All three scripts passed. No generated E2E accounts remained after cleanup.

## Additional Checks

- `python scripts/check-contract.py`: 0 contract problems; 4 backend routes are informationally unmatched.
- `python scripts/audit-static.py`: 265 Java files, 50 TypeScript files, 27 migrations; 0 errors.
- `docker compose config --quiet`: passed.
- Docker health/probes: core API, frontend, automation, PostgreSQL, Redis, RabbitMQ, MinIO, and Ollama ready; Redis returned `PONG`; RabbitMQ diagnostics ping succeeded.
- Frontend production build emits an 880 kB minified JavaScript chunk warning.

## Issues Found During Validation and Resolved

- The first unfiltered catalog E2E request failed with PostgreSQL `lower(bytea)`: null search binding was changed to a non-null empty string and the query uses that sentinel. The corrected full workflow passed.
- An initial test teardown left two temporary accounts because `audit_logs` has a restrictive user foreign key and SQL errors were not treated as fatal. Teardown now explicitly deletes dependent test rows, enables `ON_ERROR_STOP`, and checks that no E2E users remain.
- The standalone application test initially relied on the manual-ingest response for a catalog job ID; it now reads the persisted canonical catalog record before creating an application.

## Known Gaps

- No live Apify Actor run/import was executed; the real actor schema was inspected and mapper/preview behavior is covered by targeted backend tests. Live credentials and an explicit actor selection are still required.
- A complete resume-file upload and extraction against Ollama was not rerun. Unit/smoke checks covered response decoding, timeout mapping, embeddings, and short JSON generation.
- Contacts/referral, Beast Mode broker consumption/retries, Career OS/Coach persistence, resume tailoring/file retrieval, returning-user login/OAuth, real outbound email, and third-party job applications were not browser-certified end-to-end.
- Frontend development dependencies still report 19 advisories (6 moderate, 13 high); production frontend dependencies report none. They were not auto-upgraded.

## Verdict

```yaml
environment:
  docker: AVAILABLE — Docker 24.18.0; daemon responsive
  node: AVAILABLE — v24.18.0
  playwright: AVAILABLE — Chromium installation succeeded
  infra-tier: PRIMARY(Docker-based) — Compose stack and PostgreSQL used
  browser-tier: PRIMARY(Playwright) — browser flows executed against running stack
startup: PASS — docker compose up --build -d; readiness probes succeeded
integration: PASS — exit_code: 0, 300 passed, 0 failed, 0 skipped; backend suite and static/API checks
e2e: PASS — exit_code: 0, 3 browser flows; catalog, persistence, applications, saved jobs, auth, user isolation
overall: NEEDS_SIGNOFF — verified critical Jobs/Application flows pass; broader listed modules and live external integrations remain unverified
```
