# JobOS System Audit Report

## Executive summary

The reported `gradle test bootJar` Docker build failure was caused by three test fixtures
still calling pre-change constructors/dependencies. Those fixtures and additional stale tests
were updated to match the current implementation. A further backend fallback defect and
startup/networking issues affecting a first-run Compose setup were also corrected.
The functional audit also found that persisted but unscored jobs were omitted from the Jobs
catalog; the catalog now reads eligible persisted jobs independently of optional ATS scores.
The final browser workflows verify that catalog visibility and application/save state survive
API reads, page refreshes, and PostgreSQL read-back.

The exact requested startup command, `docker compose up --build -d`, completed successfully.
After startup settled, API, frontend, automation, PostgreSQL, Redis, RabbitMQ, MinIO, and
Ollama were running and responding to the checks below. This report does not claim that every
external OAuth, email, job-board, or browser-automation workflow has been end-to-end certified.

## Bugs found and fixes

### Duplicate authenticated page headers

- Audited the React routes and found that each authenticated page maintained its own header,
  navigation list, notification bell, and sign-out behavior. Career OS and Copilot used additional
  inconsistent variants.
- Added a single `AppShell` layout route around all protected authenticated pages. It now owns
  primary navigation, active-route state, notifications, role-gated Admin navigation, real logout,
  and a responsive mobile navigation menu.
- Removed duplicate page headers and notification imports from authenticated pages. Registration
  and login retain their dedicated auth layout.
- Browser verification asserts that Dashboard, Jobs, Discovery, notification controls, and all
  critical catalog/application/saved-job journeys remain usable through the shared shell.

### Frontend route performance and SPA navigation

- Added route-level lazy loading for protected feature pages. The initial shell bundle fell
  below 400 kB; dashboard and feature chunks are loaded independently.
- Added an explicit skip-to-content link and route-loading accessibility state.
- Unknown protected routes now show a recoverable not-found page instead of redirecting to a
  guessed dashboard route.
- Replaced internal full-page links and notification navigation with React Router navigation,
  preserving authentication state and React Query cache.

### Beast Mode terminal failure

- Added a DLQ listener that clears only the failed job's Beast Mode claim, returns that match
  to `NEW`, marks the run `FAILED`, appends a redacted operational error, and sends a retry
  notification. A later Run Now retry does not reprocess successful jobs or duplicate packets.
- Added the failed-run retry label in the Beast Mode UI and a focused listener regression test.

### Backend tests and provider fallback

- Updated `ReferralEmailServiceTest` to inject the current `OutboundEmailService`.
- Updated `BeastModeOrchestratorTest` to supply the outbox and notification dependencies and
  assert the current outbox behavior.
- Updated `DiscoveryControllerTest` to provide the required execution service.
- Corrected other stale backend tests: Beast Mode repository stubs, discovery preview setup,
  Docker-context assumptions in a config test, exception-log assertions, and ATS embedding
  setup.
- Fixed `UserProviderChainResolver`: it previously capped the ranked provider list before
  decrypting credentials. A provider with an unusable key could therefore consume a fallback
  slot. The cap now applies to providers with usable decrypted credentials.

### First-run Compose and frontend routing

- Set local published ports to localhost and moved the API host port default to `18080`.
- Added default local configuration and documented that the shipped development credentials
  must not be used for an internet-facing deployment. Existing `.env` values were preserved.
- Added same-origin Nginx routing for API, WebSocket, and OAuth traffic, so the browser does
  not depend on a stale `VITE_API_BASE_URL` host port.
- Added service readiness/dependency checks and automatic Ollama model pulls; passed model
  settings through to the API.
- Updated first-run documentation and `.env.example`.

### Tooling and dependency fixes

- Made the API contract script read source files as UTF-8 for Windows compatibility.
- Updated automation dependencies (including Zod) and frontend React Router, with lockfiles
  kept in sync.

### Ollama resume-extraction timeout (follow-up)

- The reported `/api/resumes/master/upload` error was caused by local CPU inference exceeding
  Spring's 120-second HTTP read timeout. Ollama's server log showed the chat request ending
  after two minutes when the client disconnected; the model had taken about 90 seconds to
  process the roughly 1,000-token prompt before generating its response.
- Increased the configurable API read timeout to 10 minutes and the Nginx API proxy timeout to
  11 minutes, so slow local inference can finish before either layer closes the request.
- Changed Ollama response decoding to read the response body as text and parse JSON explicitly.
  This handles `application/octet-stream` responses without the previous message-converter
  failure, and wraps transport/provider errors as AI-provider failures rather than generic 500s.
- Added a 10 MB Nginx upload limit to match Spring's configured multipart limit.
- Timeouts that still occur now return a sanitized 504 response with `AI_PROVIDER_TIMEOUT`;
  the read timeout can be overridden with `OLLAMA_READ_TIMEOUT_MS`.
- Made the Compose Ollama model initializer check installed models before pulling. A later
  rebuild initially failed because it tried to contact the model registry despite both models
  already being present, and that environment's IPv6 route to the registry was unavailable.
  With the idempotent check, the exact `docker compose up --build -d` command succeeded without
  registry access and all dependent services became healthy.

### Apify discovery preview reporting every job skipped

- Inspected the existing successful actor dataset rather than starting a potentially billable
  run. Its 17 records used nested `company.name` and `description.full` fields. The mapper
  could read nested company objects but did not select a usable value from the actor's nested
  description object, so all 17 records were rejected as missing descriptions.
- Kept title, company, description, and safe HTTP(S) URL validation intact. Added generic
  recursive field-path inference and nested object/array value extraction, not an actor-specific
  mapping.
- Discovery previews now persist and expose each item's raw sample, mapped fields, skip reason,
  skip message, and mapping suggestions. The UI can edit/use suggested mappings and inspect the
  raw actor payload; preview counts distinguish mappable items from imported/new jobs.
- Imports distinguish duplicate reasons from validation skips. Added migration V26 for the
  persisted preview diagnostics.
- Added coverage for nested and alternate actor schemas, invalid/missing fields, duplicate
  handling, and the dataset-fetch-to-preview diagnostics path.

### Persisted jobs missing from Jobs

- The Jobs API previously returned only jobs with a user-specific `job_matches` scoring row.
  When optional scoring failed or no resume existed, a correctly persisted job was invisible.
- Reworked the catalog query to return eligible public/current-user jobs even when there is no
  score row. Search, priority, saved-state filtering, sort, and pagination use that same catalog.
- Added per-user saved-job persistence and migration V27, including a backfill for existing
  bookmarked matches. Jobs and application mutations now retain and validate the user's job
  relationship; the dashboard handles applications whose submission date is not set.
- Fixed the unfiltered catalog query: binding a null search value caused PostgreSQL to infer
  `bytea` for a `lower(...)` predicate. The controller now binds an empty string and the query
  tests that non-null sentinel.
- Hardened E2E cleanup after a failed browser run revealed audit-log foreign keys could leave
  temporary test accounts behind. Teardown now explicitly removes dependent audit/application/
  save/match/job rows, enables `ON_ERROR_STOP`, and verifies that no E2E accounts remain.

## Validation results

| Check | Result | Evidence |
|---|---|---|
| Backend `gradle clean test bootJar --no-daemon` | PASS | Executed in the project's Gradle 8.9/JDK 21 Docker image; 40 JUnit suites, 300 tests, 0 failures/errors/skips |
| Discovery mapper/importer/preview tests | PASS | 24 targeted tests passed, including the dataset-to-preview diagnostics path |
| Ollama response/timeout handling | PASS | Tests cover JSON returned as `application/octet-stream`, HTTP failure normalization, and sanitized gateway-timeout response |
| Frontend dependency install and production build | PASS | `npm ci` and `npm run build` (TypeScript + Vite) succeeded; Vite reports an 880 kB minified JS chunk |
| Automation dependency install and build | PASS | `npm ci`, TypeScript build, and E2E script syntax checks succeeded; automation audit reported 0 vulnerabilities |
| API contract consistency | PASS | 106 backend endpoints, 102 frontend calls, 0 contract problems; 4 backend routes are informationally unmatched |
| Database migration/entity consistency | PASS | Flyway V27 applied successfully; schema migration validation passed at API startup |
| Docker Compose configuration | PASS | Validated with the existing environment and `.env.example` |
| `docker compose build` | PASS | Service images built, including the backend test/bootJar stage |
| `docker compose up --build -d` | PASS | Exact startup completed; all Compose services were running, and API/frontend/automation/PostgreSQL/Redis/RabbitMQ/MinIO/Ollama health checks passed |
| Runtime API/frontend/automation | PASS | API actuator `UP`, frontend HTTP 200, automation `/health` reports `ok` |
| PostgreSQL / Redis / RabbitMQ | PASS | PostgreSQL healthy, V27 is successful, no E2E users remain; Redis `PONG`; RabbitMQ diagnostics ping succeeded |
| MinIO / Ollama / MailHog | PASS, partial | MinIO and Ollama healthy; prior probes confirmed bucket initialization, Ollama embeddings/JSON generation, and MailHog SMTP NOOP |
| Browser E2E: catalog and user isolation | PASS | Ten persisted jobs, unscored visibility, search, pagination, sorting, second-user isolation, save/unsave, application stage, dashboard totals, refresh visibility, unauthorized request, and PostgreSQL read-back |
| Browser E2E: applications | PASS | Job-to-application relationship, stage update, dashboard counts, visible tracker state, unauthenticated rejection, and PostgreSQL read-back |
| Browser E2E: saved jobs | PASS | Save/filter/unsave state, catalog UI, refresh, unauthenticated rejection, and PostgreSQL read-back |
| API contract/static audit | PASS | 106 endpoints / 102 frontend calls with 0 contract errors; 265 Java files, 50 TypeScript files, 27 migrations, 0 static-audit errors |
| Frontend production dependency audit | PASS | `npm audit --omit=dev`: 0 vulnerabilities |
| Full frontend dependency install audit | WARN | `npm ci` reported 19 vulnerabilities in the complete dependency tree (6 moderate, 13 high); not auto-fixed |

## Remaining limitations and manual requirements

- The latest Beast Mode DLQ change and route-splitting changes were not recompiled in Docker
  or executed by the browser suite in this session because Docker Desktop is unable to start.
  Frontend and automation builds pass locally; backend Docker/Gradle and PostgreSQL browser
  validation remain blocked until Docker Desktop or Gradle is restored.

- The earlier long resume-extraction inference exceeded the old 120-second limit. The short
  Ollama JSON-generation smoke request and embeddings both passed after diagnosis, but a full
  authenticated resume-file upload was not rerun. A first startup with absent models still
  needs registry access and downloads several gigabytes of model data.
- Browser registration and the listed job/application workflows were verified. A separate
  returning-user login, OAuth provider exchange, real outbound email, and third-party job
  application were not tested and require additional interaction and/or external credentials.
- Contacts/referral, Beast Mode background retries and broker consumption, Career OS/Coach
  persistence, resume file retrieval/tailoring, and settings/integration mutations were not
  browser-certified as complete end-to-end workflows in this pass. Their APIs and code were not
  exhaustively exercised; the backend unit suite is not a substitute for those journeys.
- The stored Apify dataset was used for diagnosis, but no live actor was started and no
  authenticated browser-to-import run against a real Apify account was performed. The service
  path is covered by mocked integration tests; a live import still requires the user's Apify
  credential and explicit selection of an actor/source.
- Frontend production dependencies are clean, but the development-tool advisories listed above
  remain unresolved.
- Defaults in `.env.example` are for localhost development only. Before exposing the stack
  externally, generate unique secrets, configure HTTPS and OAuth, and protect the encryption
  key. OAuth is optional for local email/password use.

## Delivery safety

The ZIP includes `.env.example` and excludes the existing `.env`, dependency directories,
build output, and caches. The current `.env` remains untouched in the workspace.
