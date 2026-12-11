# JobOS — AI Job Search Platform (zero-cost, local-first)

Phase 1 (infra) + Phase 3 (auth) are implemented and working end to end:
Postgres + Redis + RabbitMQ + RustFS (S3-compatible storage) + Ollama + MailHog + Prometheus/Grafana/Loki, all via
Docker Compose, plus a full JWT + Google/GitHub OAuth2 auth module (Spring Boot) and a
React/TS/Tailwind frontend with working register/login/logout/silent-refresh.

## Prerequisites

- Docker + Docker Compose (that's genuinely it, for running the whole stack)
- ~10GB free disk space (mostly for the local LLM model)
- If you have an NVIDIA GPU: `nvidia-container-toolkit` installed, for fast local AI inference
  (optional — everything runs on CPU too, just slower for the AI modules that come later)

## First run

```bash
cd jobos
docker compose up --build -d
```

On first startup Compose downloads the configured local chat and embedding models (about 5GB
with defaults) before starting the API and automation service. Compose has localhost-only
development defaults when `.env` is absent; these fixed development credentials are not for
production. For an internet-facing deployment, create a private `.env` with unique generated
secrets using `scripts/generate-secrets.sh`, configure HTTPS and OAuth as needed, and back up
`JOBOS_ENCRYPTION_KEY` separately from your database.

Local CPU inference for long resume prompts can take several minutes. The API and frontend
proxy allow up to 10 minutes by default; adjust `OLLAMA_READ_TIMEOUT_MS` in `.env` if needed.

Then open:

| Service | URL |
|---|---|
| App (frontend) | http://localhost:5173 |
| API | http://localhost:18080 |
| API health | http://localhost:18080/actuator/health |
| PostgreSQL (local clients) | localhost:15432 |
| RabbitMQ management | http://localhost:15672 (username/password are in `.env`: `RABBITMQ_USER` / `RABBITMQ_PASSWORD`) |
| MinIO console | http://localhost:9001 (username/password are in `.env`: `MINIO_ROOT_USER` / `MINIO_ROOT_PASSWORD`) |
| MailHog (dev email inbox) | http://localhost:8025 |
| Grafana | http://localhost:3001 (username `admin`; password is `GRAFANA_ADMIN_PASSWORD` in `.env`) |
| Prometheus | http://localhost:9090 |

Register an account at http://localhost:5173/register — no external services required.
Google/GitHub login only appears functional if you fill in `OAUTH_GOOGLE_CLIENT_ID` etc. in
`.env` (both have free developer consoles — see comments in `.env.example`); leaving them
blank just means those buttons will error if clicked, email/password still works fully. Google
sign-in requires Google's verified-email claim. GitHub sign-in currently requires an email on
the GitHub profile; private GitHub emails need a future `/user/emails` integration.

## Local (non-Docker) development

Useful for fast iteration on one piece without rebuilding containers:

```bash
# Infra only
docker compose up -d postgres redis rabbitmq minio ollama mailhog
# PostgreSQL is available to host tools at localhost:15432 (container port remains 5432).

# Backend (needs a local JDK 21 + Gradle 8.9, or use your IDE's built-in Gradle)
cd backend/core-api
gradle bootRun
# NOTE: no gradlew wrapper jar is committed in this environment (it's a binary that needs
# network access to generate). Run `gradle wrapper --gradle-version 8.9` once yourself if
# you'd rather use `./gradlew` — or just use a local Gradle install / your IDE.

# Frontend
cd frontend
npm install
npm run dev

# Automation service (Application Copilot, Module 10)
cd automation
npm install
npx playwright install --with-deps chromium   # needed once if running outside the Docker image
npm run build
npm run test:unit                             # network-safety and local-AI timeout/error tests
npm run dev
```

## Testing

```bash
cd backend/core-api
gradle test          # JwtServiceTest covers token issuance, tampering, expiry, wrong-secret rejection
```

## Production deployment note

The production overlay uses Docker Compose's `!reset` merge tag to remove the base file's
local API/frontend host-port publications. Use Docker Compose **v2.24.4 or later**; do not
deploy the production overlay with older Compose clients.

## Admin panel

`SecurityConfig` has required `hasRole("ADMIN")` on `/api/admin/**` since Phase 3 — guarding a
controller that did not exist until now. The JWT already carried a `role` claim and
`JwtAuthFilter` already granted `ROLE_<role>`; only the functionality behind that rule was
missing.

It provides a system-wide stats dashboard (users, active/disabled, Beast Mode adoption, jobs
ingested, applications, resumes tailored, referrals sent, cover letters, Beast Mode runs) and
paginated user management: change roles, disable an account (revokes its sessions immediately,
without requiring the owner's password) and re-enable it. An admin cannot demote themselves
(`409 CANNOT_DEMOTE_SELF`), since in a single-admin setup nobody could undo that.

There is deliberately no self-service way to become an admin. For local use:
```sql
UPDATE users SET role = 'ADMIN' WHERE email = 'you@example.com';
```
The frontend hides `/admin` from non-admins, but that is a convenience only; enforcement is
server-side.

## AI Hub (provider-independent AI layer)

Every AI call goes through one seam, `AiHub`. Business services never talk to a provider; they
say what task they are doing and who is asking, and the hub decides who handles it.

```
business service ──► AiHub.chat / generateJson / embed (AiCallContext = task + user)
                        │  1. the user's own cloud models for this task, best first - only providers they
                        │     added, only while their cloud switch is on          (docs/AI_PROVIDERS.md)
                        │  2. then the local provider, honouring operator routing (jobos.ai.routing.*)
                        │  3. every attempt is capability-checked, timed, counted and token-metered
                        │  4. first success wins; a provider-wide failure skips that provider's other models
                        ▼
                   AiProvider  ──►  cloud: OpenAI-compatible · Claude · Gemini     local: Ollama
```

**Phase 1 (done).** `AiProvider`, `AiCapability` (`CHAT`, `JSON_GENERATION`, `EMBEDDING`),
`AiTaskType`, config-driven routing and runtime fallback, per-call metrics and three Grafana
panels. The 8 services that used to inject `OllamaClient` now depend on `AiHub`; `OllamaClient`
is gone and `OllamaProvider` holds the same logic. With default config (empty routing maps)
behaviour is unchanged: every task resolves to Ollama.

**Phase 2b — bring your own AI provider (complete).** A user can add their own API keys for
OpenAI, Claude (Anthropic), Gemini, Groq, DeepSeek, Together AI or OpenRouter under
**Settings → AI providers**. For each task JobOS then uses the best model from *only the providers
that user added*, tries the next lower model if one fails, and finishes on the local model. Keys are
stored encrypted (AES-256-GCM), never shown again, and used only while the user's cloud switch is
on; embeddings always stay on the local model.

The full reference — how the chain is built, the security and privacy model, the HTTP API,
configuration, operations (the encryption key, backups) and troubleshooting — is in
**[docs/AI_PROVIDERS.md](docs/AI_PROVIDERS.md)**.

**Before you rely on it:** the adapters were exercised against stand-in servers on localhost, not the
live providers; the default model ids and the per-task provider ordering are my judgement and
unverified; the Settings UI has never been opened in a browser; and the full Gradle build and the
Mockito-based tests have not been run. See "What was verified, and how".

**Known gaps:** the Node `automation/` service uses a separate fixed-purpose authenticated local
model proxy rather than the provider hub; prompts are still constants inside each service
(a versioned prompt registry is a separate proposal); there is no user-facing cost dashboard yet
(the token metrics feed Grafana only).

## What's real vs. what's next

**Job discovery and import:** each user connects **their own** Apify account; tokens are encrypted and user-bound. Discovery sources are owner-scoped, begin disabled, require preview before scheduling, and use bounded item counts and schedules. Discovery can now search the authenticated user's Apify Store with a plain-language query and show Store metadata before the user explicitly selects an Actor. JobOS then inspects safe Actor metadata, example input and the latest build's JSON input schema when the Actor publishes one. The ordinary Discovery form renders supported scalar, enum, boolean and primitive-array inputs; complex schemas remain available through the advanced JSON editor. No shared Apify key or invented Actor IDs are used. Actor execution, mapping, validation, deduplication, persistence and ATS scoring have separate visible diagnostics; imported jobs are read from the canonical Jobs catalogue. Live use still depends on the user's Apify credential and Actor permissions, and Store search/Actor execution require live account validation before release.

**Application Copilot session lifecycle:** the core API persists session ownership and lifecycle summaries in PostgreSQL (migration V29). This allows a user to read submitted/failed/discarded/expired summaries after the browser context closes and prevents a core API restart from losing ownership. The Playwright browser context itself is intentionally ephemeral, has a ten-minute TTL, and does not survive an automation-service restart. Screenshots and resume contents are not stored in the session registry. Confirmed external submissions update the application tracker transactionally and idempotently.

**Under discussion — autonomous applying** ([docs/PROPOSAL-autonomous-apply.md](docs/PROPOSAL-autonomous-apply.md)):
what it would take for JobOS to apply without a click, what is missing today (sending email as the user, a resume
file to attach, a policy layer), why LinkedIn automation is excluded, and a ladder of autonomy levels. It waits on
your answers.

**Working now:**
- Full auth (register, login, JWT + rotating refresh tokens, Google/GitHub OAuth2, rate-limited
  login, logout-everywhere)
- **Job ingestion** from Greenhouse, Lever, and Ashby's public job-board APIs (configure which
  companies to track in `.env`/`application.yml` under `jobos.ingestion.boards` — starts empty,
  you choose), plus manual JD paste-in for anything else (e.g. a LinkedIn posting)
- **Master resume upload** (paste as plain text) — AI extracts skills/experience/education,
  computes an embedding for semantic matching
- **ATS scoring engine** (SAD §5): every job gets a fully explainable 0-100 score broken into
  keyword-overlap, semantic-similarity, and experience-fit sub-scores, bucketed into
  GREEN/YELLOW/RED priority
- **Resume tailoring** (Module 2): LLM rewrites bullets in XYZ format under a strict
  no-fabrication prompt, compiles to PDF (Tectonic) + DOCX (Pandoc), stores in MinIO, with
  ATS before/after scoring, a real line-diff view, and version rollback
- **Application tracker** (Module 4): stage board (Applied → OA → ... → Offer/Rejected/
  Ghosted), a full append-only audit timeline per application, and a scheduled follow-up
  reminder job (3/7/14 days). Follow-ups are drafted by default; when `autoSendFollowups` is
  explicitly enabled and a recipient has been saved for that application, Beast Mode sends them
  automatically and records the result in the timeline
- **Referral finder** (Module 3): contacts can be added manually or discovered using the
  optional user-configured Hunter domain-search API. JobOS does not guess employee email
  formats. Contacts can be edited and soft-archived; archiving preserves existing referral
  history. Editing an address clears provider verification. The LLM drafts a personalized
  referral request from your resume + the target role. When `autoSendReferrals` is enabled,
  Beast Mode sends only to a provider-verified work email with confidence >= 90%; otherwise the
  draft remains available for manual review. SMTP acceptance is shown separately from opens;
  open pixels may be blocked by email clients, and reliable reply tracking needs a supported
  inbound-mail integration.
- Frontend: Jobs list, Resume upload, Resume tailoring + diff view, Kanban-style Application
  tracker with a timeline/follow-up/referral drawer, a Contacts page, and Beast Mode's control
  panel + run history
- **Beast Mode** (Module 9): one click chains everything above into an actual async pipeline
  over RabbitMQ — scan scored jobs above your ATS threshold → tailor resume → create tracked
  application packet (only if tailored ATS hits 85+; otherwise flagged for manual review) →
  discover contacts when enabled → send eligible verified referral requests when enabled →
  submit applications on supported allow-listed employer portals when auto-submit is enabled,
  subject to daily caps and portal safety gates. Every external action is separately opt-in in
  Settings. CAPTCHA, MFA, consent/legal declarations and unresolved required questions pause for
  the user; LinkedIn login/Easy Apply automation is not supported. This is also the first real
  **Module 13 agent**: the resume-tailoring step runs as its own `@RabbitListener` consumer
  with bounded retry + a dead-letter queue, not a synchronous mega-function
- **Analytics dashboard** (Module 5): application funnel by stage, response rate, ATS score
  trend over time, per-company breakdown, and a 7-day summary — real aggregation queries over
  everything tracked so far, not mocked data
- **AI Career Coach** (Module 6): a real chat interface where the LLM's system prompt is
  assembled each turn from the user's actual master resume, live application pipeline, and
  aggregate missing-skills data — genuine RAG in the sense of "grounded in your real data,"
  scoped intentionally small (no vector-DB-and-reranker pipeline, because there's no large
  corpus to search — it's one person's job search). Skill-gap ranking is deterministic
  frequency counting, not an LLM guess, specifically so it can't hallucinate a skill gap that
  isn't actually there in your scored jobs
- **Application Copilot** (Module 10): a separate Node/Playwright service (`automation/`) that
  opens a real browser, detects the ATS platform (Greenhouse/Lever/Workday/Ashby/
  SmartRecruiters) from the URL, and fills recognized form fields — deterministic lookups
  (name/email/phone/etc.) from your resume where possible, the LLM only for genuinely
  open-ended questions ("why do you want to work here?"). Beast Mode can ask it to submit only
  when the user has enabled auto-submit, the employer domain is allow-listed, the daily cap is
  available, and the form passes safety checks. The service attaches the tailored PDF where
  supported and stops at CAPTCHA, MFA, required consent/legal declarations, unknown required
  questions and unsupported forms. Standalone Copilot sessions remain interactive and require
  the user's explicit submit action.
- **Interview Predictor** (Module 11): interview/response probability, a difficulty score, and
  an expected-response timeline — computed *only* from this job's own ATS sub-scores and the
  user's own historical application outcomes. There's deliberately no fake "company hiring
  trends" or "competition level" factor: those would need real labor-market data we have no
  honest free source for, and a fabricated number dressed up as a prediction is worse than not
  having it. A confidence score (0% with zero tracked applications, scaling up with more
  history) makes explicit how much of a guess the rest still is rather than hiding that behind
  false precision
- **Monitoring** (Module 14): Prometheus/Grafana/Loki weren't just running empty — added a
  `MetricsService` recording real business events (jobs ingested by source, ATS scores by
  priority bucket, resumes tailored by whether they hit the 85 ATS target, applications
  created, referrals sent, Beast Mode runs and per-job agent outcomes, resume-tailoring
  latency), and a provisioned Grafana dashboard (`jobos-overview`) graphing exactly those
  metrics alongside the free JVM/HTTP metrics Spring Boot Actuator already exposes
- **Cover letters + a second Module 13 agent**: cover letter generation was referenced
  throughout the original spec but never actually built until now — and it's built as a
  genuinely async agent (`CoverLetterAgentListener`), not a synchronous controller call like
  resume tailoring. The request returns a `PENDING` record immediately; the frontend polls
  until it flips to `COMPLETE`/`FAILED`. Same bounded-retry + DLQ pattern as the resume-tailor
  agent, on its own queue — proving the Module 13 "agent" shape generalizes rather than being
  a one-off for resume tailoring alone
- **Notifications** (Module 7): real WebSocket push (STOMP over SockJS, authenticated via the
  same JWT the rest of the app uses — no sessions/cookies, auth happens on the STOMP CONNECT
  frame itself) plus persisted notification records, so nothing is lost if you're not
  connected when it fires. Wired into resume-ready, cover-letter-ready, referral-opened, and
  Beast-Mode-run-complete events. A bell icon with unread count and a dropdown list now sits
  in every page header
- **Interview Coach — third Module 13 agent**: tailored mock interview questions (5
  behavioral, 3 technical, each with a one-line tip), generated the same async way as
  cover letters — own queue, own bounded retry + DLQ, `PENDING` → poll → `COMPLETE`/`FAILED`.
  Three agents now share the exact same structural shape, which is what actually validates
  Module 13's premise: it's a repeatable pattern, not three different one-offs that happen to
  look similar
- **Real resume file upload** — closing a gap flagged all the way back in Phase 1: uploading
  your actual `.pdf`/`.docx` resume now does real text extraction (Apache PDFBox for PDF,
  Apache POI for DOCX) rather than requiring you to copy-paste text into a textarea. Both
  paths (upload a file, or paste text) feed the exact same extraction pipeline underneath, so
  neither is a second-class citizen. Handles the real edge cases honestly: password-protected
  PDFs and scanned image-only PDFs (no extractable text layer) get a clear error message
  telling you what's wrong and what to do about it, rather than silently failing or crashing
- **Password reset** — another gap from the original Phase 3 auth build: forgot/reset password
  now exists, with the same security discipline as the refresh-token system (opaque random
  token, only its SHA-256 hash ever stored, single-use). The forgot-password endpoint always
  responds identically regardless of whether the email exists, belongs to an OAuth-only
  account, or hit the rate limit — anything else would let an attacker use the endpoint to
  discover which emails have accounts. A successful reset revokes every other active session,
  since that's exactly the moment you want a potentially-compromised session to stop working
- **Email verification** — `users.email_verified` has existed since the very first migration
  but nothing ever actually set it to true for a local account (only OAuth logins got it for
  free). Same hashed/single-use token pattern as password reset. This is a soft nudge, not a
  hard gate — nothing currently blocks an unverified user from using the app, which matches
  how most products behave at this stage rather than adding friction for its own sake. A
  yellow banner with a resend button shows up on the dashboard until verified
- **Account deletion + data export** (Settings page) — `users.deleted_at` existed since Phase
  3's schema but had no endpoint to actually use it. Deletion is a soft delete (the row and
  data stay in place, nothing cascades) requiring password re-confirmation for local accounts
  specifically so a hijacked-but-still-valid session can't silently delete the account without
  re-proving the password. Data export is a real GDPR-style JSON download of profile, master
  resume, tracked applications, and contacts — downloadable directly from Settings
- **Resume version history + rollback, now actually reachable** — `GET /versions` and `POST
  /rollback` existed since Module 2 but nothing in the frontend called them. The tailored-resume
  page now shows every version for a job with its ATS score and which is active, with one-click
  restore. `atsScore`/`isActive` were also added to the API response — they sat on the entity
  but were never serialized
- **`salaryOffered` is now settable** — it existed on `Application` and was exposed read-only,
  but nothing could set it. Moving a card to Offer prompts for the salary (a plain
  `window.prompt`, deliberately simple) and records it on the application and its audit timeline
- **Historical note — referral auto-send was previously removed, then implemented** — the
  current source persists `autoSendReferrals` and Beast Mode sends only to a provider-verified
  work email with confidence >= 90% when the user explicitly enables that permission. This
  historical decision no longer describes current behavior
- **Application Copilot profile data, actually populated now** — the automation service has
  always had logic for phone/LinkedIn/GitHub/portfolio/work authorization/notice period/years of
  experience, but none of that data existed, so those fields were blank on every session. Added
  the profile fields (Settings section, migration V13) and wired `yearsExperience` through from
  the resume extraction
- **Cover letters sign with your real name** — the cover-letter agent guessed the name from the
  first line of the resume; it now uses `User.fullName` (the old heuristic stays as a fallback)

**Try it:**
```bash
# 1. Add a couple of companies to track in .env or application.yml, e.g.:
#    jobos.ingestion.boards.greenhouse=["stripe","airbnb"]
# 2. Register an account, then paste your resume at /resume
# 3. Trigger ingestion + scoring:
# Needs a logged-in user's token; the Jobs page's "Find new jobs" button does the same thing. Limited to 5 per hour per user.
curl -X POST http://localhost:8080/api/jobs/ingest -H "Authorization: Bearer <access token>"
curl -X POST http://localhost:8080/api/jobs/rescore -H "Authorization: Bearer <your access token>"
# 4. Enable Beast Mode at /beast-mode, then click "Run now" — watch RabbitMQ's management UI
#    (http://localhost:15672) to see the resume-tailor queue actually processing messages
```
(Ingestion runs hourly; follow-up drafts generate daily at 9am; Beast Mode runs daily at
8:30am for anyone opted in — all automatic once configured. Check MailHog at
http://localhost:8025 for any sent emails.)

**Not yet built:** the last two Module 13 agents as separate async consumers (analytics,
career-coach — the analytics dashboard and coach chat both work today, just as synchronous
request/response rather than queued agents, which is arguably the right shape for a live
dashboard and a chat interface anyway), native browser Push API notifications (Module 7's
in-app WebSocket notifications are real; push notifications for when the tab isn't open are
not), and Module 14's distributed tracing / custom log-search dashboards. Say which one to
build next, or ask about anything already built.

## Production hardening

- **The JWT secret can no longer ship as the placeholder.** The default placeholder is 44
  characters — long enough to pass the "≥32 characters" check by itself — so the app now
  rejects that exact string explicitly, and `make up` generates real secrets for you.
- **The refresh-cookie `Secure` flag is a setting**, `JOBOS_COOKIE_SECURE`, not a hardcoded
  `false` with a comment to remember. It defaults to `false` so local HTTP keeps working, and
  is applied consistently when the cookie is set and when it is cleared (logout, account
  deletion).
- **Backups exist**: `scripts/backup.sh` (Postgres dump + MinIO data) and `scripts/restore.sh`,
  wired to `make backup` / `make restore TIMESTAMP=...`, with a cron example inside the script.
- **A real port collision was fixed**: Loki and the automation service both claimed host port
  3100, so Docker would have refused to start one. Loki no longer publishes a host port (only
  Grafana ever queries it, over the internal network).
- **Infrastructure ports bind to `127.0.0.1` only** — Postgres, Redis, RabbitMQ, MinIO,
  Ollama, MailHog, Prometheus and Grafana — so a cloud VM never exposes them to the internet.
  `core-api`/`frontend`/`automation` stay broadly bound because a browser has to reach them;
  in production Caddy fronts them (below).
- **CORS audited**: scoped to a configurable origin (not `*`), credentials paired correctly.
- **Docker builds are reproducible and isolated from your machine.** The frontend and automation
  images now install with `npm ci` against the committed lockfiles (they used `npm install`
  against `package.json` alone), and a `.dockerignore` keeps a locally-installed `node_modules`
  out of the build context — previously `COPY . .` would overwrite the image's Linux install with
  yours, which fails when yours came from Windows or macOS. `backups/` and build caches are now
  git-ignored too, since backups hold user data.
- **Backups carry users' AI provider keys, encrypted.** They can only be read with the same
  `JOBOS_ENCRYPTION_KEY` from `.env`: keep a copy of `.env` somewhere safe, but not next to the
  backup, which would defeat the encryption. Restoring with a different key breaks nothing — the
  stored keys just stop being readable and users re-enter them under Settings → AI providers.
  `scripts/backup.sh` and `scripts/restore.sh` now say so.
- **Errors are no longer silent or mislabelled.** The global exception handler's catch-all used to
  log nothing — an unexpected server error left no trace anywhere — and to turn Spring's own client
  errors into 500s: malformed JSON, an unknown enum value, a non-UUID path variable, a wrong HTTP
  method. Server errors now log with a stack trace, and client errors keep their proper status
  (400, 405, 415 ...). The text of a rejected request is deliberately neither echoed nor logged,
  because on the provider endpoints it can contain an API key.
- **`scripts/check-contract.py`** reads every frontend API call and every backend controller and
  reports any disagreement: a call to an endpoint that does not exist, a response field the frontend
  expects but the server never sends, a request field the server ignores or requires, a query
  parameter nothing reads. It currently reports none across 72 endpoints and 70 calls (the first,
  stricter-than-necessary runs flagged 27 items; every one was a flaw in the checker, not the code —
  nested object types, comments in records, semicolon-separated type literals — and each was fixed
  in the checker). Python 3 standard library only; run it whenever an endpoint or an `api/*.ts`
  module changes. It is a regex reader, not a compiler, so it skips what it cannot parse.
- **`scripts/smoke-ai-providers.sh`** drives the whole AI-provider API against a *running* stack
  (about 55 checks: authentication, validation, encryption, ownership between users, the privacy
  switch, per-task preferences, and the error handling above) and is the quickest way to learn
  whether the real wiring works. Run it after `make up`. It needs only bash and curl.

## Production deployment (automated)

Prerequisites: a server with Docker, and a domain whose DNS A record already points at it
(Let's Encrypt verifies ownership over port 80).

```bash
cp .env.example .env
echo "DOMAIN=yourdomain.com" >> .env    # or edit .env directly
make prod-up
```

`make prod-up` (1) replaces every placeholder secret — `JWT_SECRET`, `JOBOS_ENCRYPTION_KEY`,
`POSTGRES_PASSWORD`, `RABBITMQ_PASSWORD`, `MINIO_ROOT_PASSWORD`, `GRAFANA_ADMIN_PASSWORD` —
with real random values (idempotent; it never touches a value you already set, and appends
any that are missing from an older `.env`); (2) refuses to continue if `DOMAIN` is blank;
(3) starts the stack through `docker-compose.prod.yml`, which adds **Caddy** — automatic
Let's Encrypt certificates and renewal, no certbot — as the *only* public entry point (`core-api`
and `frontend` stop publishing host ports); (4) turns `JOBOS_COOKIE_SECURE` on and points
`JOBOS_PUBLIC_BASE_URL` at your `https://` domain. Companions: `make prod-down`,
`make prod-logs`, `make prod-ps`.

Still manual, on purpose: swapping MailHog for real SMTP (`SMTP_HOST`/`SMTP_PORT`), and
scheduling `make backup` in cron. Not verifiable here: Caddy's Let's Encrypt handshake and the
exact merged output of the two compose files — both need Docker and a real domain.

## What was verified, and how (read this before trusting the build)

**This tree was reconstructed.** After a sandbox loss destroyed the working copy and the latest
zip, phase 18 was rebuilt by replaying every logged file creation, edit and shell command from
the saved conversation transcripts (0 edit conflicts; file counts matched the recorded phase-18
counts exactly), and phases 19 onward were re-applied from the conversation with exact-match
assertions. Treat it as functionally equivalent to what was delivered before, not
byte-identical — compare against any zip you downloaded earlier if you need certainty.

**Actually executed:**
- Frontend: `tsc --noEmit`, ESLint and the Vite production build all exit 0 — including the
  admin page and the other files added after the last earlier type-check.
- Automation service: `tsc` and build exit 0.
- Java, with real `javac` on the sandbox JVM: the real `AesGcmSecretCipher` passes the real
  `AesGcmSecretCipherTest` (15/15); and the real `AiHub`, `OllamaProvider`, `MetricsService`
  and value types were compiled against real Jackson/SLF4J (Spring and Micrometer replaced by
  minimal stand-ins, Lombok desugared by hand in throwaway copies) and passed 14 scenarios —
  routing, runtime fallback, pinned embeddings, token metering, provider response parsing.
- Java, with real `javac` 17 and real Lombok: the real provider entities, builders,
  `UserAiProviderService`, audit and crypto classes compiled and passed 20 scenarios against
  in-memory fakes, and the real Mockito-based test file type-checks against stand-in Mockito
  signatures (compiled, not run). The three cloud adapters passed 22 tests against a real HTTP
  server on localhost: actual headers, bodies and paths, error classification, key redaction,
  timeouts, unreachable hosts and refusal to follow redirects.
- End to end, the whole feature wired for real: the actual hub, chain resolver, provider
  service, encryption and all three adapters, with in-memory repositories and a genuine HTTP
  server per provider. 11 scenarios pass — the best model for the task answers first, a light
  task gets a fast model from the provider best at it, only the providers the user added are
  called, a failing model drops to the next lower one, a bad key abandons that provider, a
  missing model falls to the lower tier, everything failing ends at the local model, switching
  cloud use off sends nothing anywhere, embeddings never leave the local model, and a key only
  ever appears in its own provider's header — never in a body, URL or audit entry. Alongside
  it: 9 hub-chain scenarios and 11 model-catalog tests. The Mockito-based tests (the chain
  resolver's and the older hub routing tests) compile against stand-in signatures but were not
  run.
- The HTTP layer: 8 connection-test scenarios against a real HTTP server (the cheapest model is
  used, a user's model override wins, a rejected key is reported as failed with a message that
  does not contain the key, a test works with cloud use switched off, each provider family is
  tested through its own adapter, the 11th test in an hour never reaches the provider, another
  user's provider is not found, an unreadable stored key is reported rather than crashing), 8 on
  pins and result recording, 4 on the controller (the user always comes from the principal; the
  right statuses), and 5 on the Redis limiter. The controller is called directly, not through
  Spring MVC — routing, JSON binding and the security filter chain are not exercised here.
- The corrected exception handler: 4 tests (malformed input is a 400 and is neither echoed nor
  logged; a wrong HTTP method keeps its 405; an unexpected error is a generic 500 that is logged
  with its stack trace) run against stand-ins for Spring's exception classes, so the assumption
  that those classes behave as stubbed is confirmed only when you run `gradle test`.
- The smoke script itself was tested against a mock API: a faithful mock passes all 57 checks, a
  mock that leaks the key fails exactly the two "never returned" checks, a mock that answers bad
  input with 500 fails exactly the three "400, not 500" checks, and an unreachable stack exits 2.
  That proves the script, **not the application** — running it against your stack is the real test.
- Job discovery: Apify actor inspection, credential isolation, source ownership, preview/import diagnostics, mapping suggestions, normalization, idempotent import and separate ATS scoring lifecycle are implemented. The Apify API and mapping tests use a local stand-in server; no live Actor or paid run was executed during this build.
- A full regression of every test class that can run here (24 classes, 201 tests, none failing). The Mockito-based tests
  and `JwtServiceTest` cannot be built in this sandbox and were not run.
- Static checks across the tree: brace balance, internal imports, package/directory match,
  Flyway sequence V1–V14, YAML/JSON validity, shell syntax, `make -n` dry-runs, and a real run
  of `generate-secrets.sh` (fresh, idempotent, and the upgrade case).

**Not executed anywhere yet:** any live call to OpenAI, Claude, Gemini or the other providers (no
keys or network access here — the adapters were verified against a local stand-in server only),
the full Gradle build, the rest of the JUnit suite (it needs
Mockito and Spring), Hibernate validating the entities against V1–V14, RabbitMQ message flow,
real Ollama calls, Playwright (its browser download is blocked here), and the Docker stack.
`AiHubTest` itself needs Mockito, so it has not been run as written (its scenarios were run
through the harness above). Run `gradle test` and `make up` on your machine before trusting it.

## Notes on the "zero-cost" claim

Every container here is open-source and self-hosted — nothing here requires a credit card.
The one real resource cost is your machine's own RAM/CPU/disk running these containers plus
a local LLM. If you ever deploy this to a public server instead of your own machine, *that
server* costs money (a VPS, electricity, etc.) — the SAD's scalability section (§9) covers
where that first becomes true (around the 10,000-user mark).


### Contact lifecycle (V30)

- `contacts.is_active` provides soft archiving. Removing a contact from the active list never
  physically deletes their referral email history.
- `contacts.updated_at` records changes. The active-owner index supports user-scoped lists.
- When a user edits a contact's email address, JobOS clears provider verification and records
  the changed address as `USER_PROVIDED`; the old verification is never inherited.
- Contact add, edit and archive actions refresh contact and dashboard data.

### Application Copilot session registry (V29)

- `application_copilot_sessions` stores the authenticated owner, job, selected resume, auto-submit preference, status and 10-minute expiry for each browser session.
- Core API restarts no longer lose session ownership. If the automation service restarts or expires its live browser context, JobOS marks the session expired and asks the user to start a new one.
- Confirmed submissions update the application and job-match state in the same database transaction as the session's terminal state. Duplicate confirmation calls do not create duplicate applications.
- Terminal session metadata is retained for 30 days and then purged automatically. Resume text and screenshots are intentionally not persisted in this registry.


### Current completion work (November 20, 2026)

- Contacts now support company filtering, editing and soft archiving. Existing referral records
  remain attached to archived contacts. A changed email loses provider verification until it is
  verified again through a supported source.
- Referral sending now displays the actual returned status. Expected SMTP delivery failures are
  stored as `FAILED` without a false success message; unexpected database/programming errors
  are not swallowed by the email handler.
- Email and Hunter-provider error logs avoid recipient/subject data and raw exception strings
  that could contain credential-bearing request URLs.

- Actor inspection uses Apify's documented `GET /v2/acts/{actorId}` response for title, description, deprecation, example input and the latest build id; the published input schema is read from `GET /v2/actor-builds/{buildId}` (`actorDefinition.input`, with deprecated `inputSchema` as a fallback). The UI never renders deployment keys or other secret Actor metadata.
- Application Copilot session metadata is persisted in PostgreSQL. Live browser contexts remain ephemeral and expire after ten minutes; a browser restart requires a new session.
- Resume references, job visibility and referral/application associations are checked against the authenticated user before creating or exposing linked records.
- Resume compilation redirects child-process output to bounded temporary log files to avoid waiting on a full OS pipe.
- Verification in this environment is static/syntax-level only: see `FLAGSHIP_COMPLETION_REGISTER.md`, `PHASE2_COMPLETION_REPORT.md` and `PHASE3_COMPLETION_REPORT.md` for exact checks and environment limitations. Gradle tests, npm build, Docker and live integration tests are not claimed as passed.

> **Verification note for this ZIP (November 20, 2026):** Older audit notes elsewhere in this README are historical records from earlier snapshots and are not evidence that this ZIP passed the same checks. For the current delivery, use `FLAGSHIP_COMPLETION_REGISTER.md`, `PHASE2_COMPLETION_REPORT.md` and `PHASE3_COMPLETION_REPORT.md`. In this environment, static/API checks and syntax parsing passed; full Gradle/JUnit execution, dependency-backed frontend/automation builds, live Flyway migration, Docker startup and full browser/integration journeys were not executed.

## Resume workflow safeguards (Phase 3)

- File-based master resume uploads accept PDF, DOCX, and UTF-8 TXT only. The backend validates file signatures where applicable, rejects binary/invalid UTF-8 TXT content, enforces the 10 MB file limit and requires 50–50,000 characters of extracted resume text.
- The Tailored Resume page does not automatically trigger a new AI generation on page load or refresh. Users explicitly choose **Generate tailored resume** or **Generate new version**.
- Existing active versions are loaded from version history. Stored PDF/DOCX artifacts can request a fresh one-hour download link through the owner-checked resume download API.
- Resume upload and download changes include regression tests; runtime verification still requires the Gradle, PostgreSQL, MinIO, Docker and Playwright test environment.

Latest development-phase notes: see `PHASE3_COMPLETION_REPORT.md` and `FLAGSHIP_COMPLETION_REGISTER.md`.

## Phase 6 security remediation notes

The production overlay now requires explicit database, RabbitMQ, object-storage, JWT, encryption, automation and model-proxy secrets. `scripts/generate-secrets.sh` creates unique values for both automation tokens. The API validates production credentials at startup, rejects checked-in sample values and rejects reuse across services. Keep `.env` out of version control and rotate any credentials previously used outside a private local environment.

The browser automation worker runs as `pwuser`, with a read-only root filesystem, bounded `/tmp`, shared memory, CPU, memory and process limits. For Linux production hosts, apply the Docker egress policy **before** starting the production Compose stack:

```bash
sudo ./scripts/apply-automation-egress-firewall.sh
docker compose -f docker-compose.yml -f docker-compose.prod.yml up --build -d
```

The production overlay reserves `172.29.240.0/24` for JobOS. Check that this subnet does not overlap an existing host/VPN/Docker network before deployment. The firewall permits the automation container (`172.29.240.10`) to reach only the authenticated model proxy (`172.29.240.31:3200`) on private IPv4 addresses; it blocks direct access to Ollama (`172.29.240.30:11434`) and all other private, loopback, link-local, metadata and reserved IPv4 destinations. The overlay disables IPv6 on this network. This host policy is not automatically installed by Compose; production deployment is incomplete until the script is applied and its `JOBOS_AUTOMATION_EGRESS` chain is verified.

Cookie-authenticated refresh and logout now require an allowed `Origin` (or matching `Referer`). Forwarded client IPs are trusted only when the TCP peer is an explicitly configured proxy. The production overlay pins Caddy to `172.29.240.2` and configures that peer as trusted.

Custom user LaTeX templates are temporarily disabled. The resume LaTeX builder no longer injects or queries the user-template repository, so legacy rows remain inert; resume content is escaped including backslashes before the built-in template is compiled. Re-enable custom templates only after implementing a separate, disposable compiler worker with no API secrets, no network, read-only filesystem, strict resource limits and bounded output.

Prometheus scraping of the core API has been disabled until a private/authenticated management endpoint is configured. Health remains exposed for container health checks; the production Caddy configuration blocks `/actuator/*` from the public domain.

### Phase 9 Beast Mode reliability safeguards

Beast Mode now uses an atomic `NEW → PROCESSING` claim for each queued job, with a 30-minute stale-lease recovery and bounded requeue attempts. Per-run counters are updated under a database row lock. RabbitMQ redeliveries reuse existing application and cover-letter records instead of creating duplicate packets. A portal submission attempt is durably marked before the browser side effect; an uncertain outcome is routed to manual review rather than blindly resubmitted. Daily automatic-submission capacity is reserved under the user's preferences row lock, and only automatic Copilot submissions count against that quota. User-facing job status updates cannot forge internal processing, prepared, manual-review or applied states.

Cover-letter generation now verifies application ownership and job association, publishes after its database transaction commits, and ignores duplicate queue deliveries after a terminal result. Beast Mode run history returns per-job errors so partially successful runs are diagnosable instead of appearing silently successful.
