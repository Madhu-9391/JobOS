# JobOS Phase 9 — Behavior and Reliability Remediation Report

Generated: 2026-11-22T17:11:48.548011+00:00
Source of truth: Phase 8 archive provided in this conversation, extracted to `/mnt/data/jobos-phase9-audit/jobos`.

## Executive summary

The latest debugging pass focused on the Beast Mode workflow that the product is intended to automate end-to-end. It found and corrected queue idempotency, duplicate-submission risk, daily quota races, incorrect run accounting, cover-letter ownership/queue behavior, user-forgeable workflow states, and missing run error visibility. This is a source-code remediation release, **not a production certification**.

## Confirmed defects addressed

1. **RabbitMQ duplicate deliveries could process one job more than once.** Added an atomic database `NEW → PROCESSING` claim and a processing timestamp/attempt counter. Duplicate messages that cannot claim an item are ignored.
2. **Worker crashes could leave a job stuck forever.** Added a scheduled stale-lease recovery that requeues the same work through the outbox and bounds recoveries. A job that exceeds the recovery limit is released for a later run and reported for review.
3. **A single failed job could mark the entire Beast Mode run FAILED and cause unrelated messages to be skipped.** Failures are now recorded per job; other jobs in the run continue. A run completes after all of its remaining NEW/PROCESSING items finish.
4. **Retry attempts inflated application and referral counters.** Application packet creation increments the run counter only in the same transaction that first creates the packet. Referral draft creation and its run counter are also atomic and idempotent.
5. **Already-applied jobs could be tailored or submitted again on message redelivery.** The worker checks existing application state before tailoring. Confirmed applications are not resubmitted.
6. **An uncertain portal submission could be blindly repeated after a worker crash.** The application is marked immediately before the external browser action. A later retry with an unresolved marker is sent to MANUAL_REVIEW rather than re-submitted. Unconfirmed outcomes are also exposed in run errors.
7. **Concurrent Beast Mode jobs could all pass the same daily auto-submit quota.** A per-user row-locked reservation now reserves capacity before browser automation. A reservation is rechecked before the remote side effect and released only when the browser confirms no submit action was attempted. The limit is an attempt limit; uncertain attempts remain reserved for safety.
8. **Manual application tracking incorrectly counted toward the automatic submission limit.** Submission events now distinguish `AGENT:copilot-auto` from `USER:copilot`; only confirmed automatic submissions contribute to the historical count.
9. **The Copilot service could start a new portal session for an already tracked or uncertain application.** New sessions are rejected for non-PREPARED application stages or a prior uncertain auto-submit attempt.
10. **Cover-letter generation did not verify application ownership/job association and could publish before the database commit.** It now checks the user's visible job and owned application association, publishes after commit, re-publishes pending records on retry, and the consumer locks each cover-letter row and skips already terminal duplicate deliveries.
11. **The user-facing job status endpoint could forge system-owned statuses.** It now allows only NEW/HIDDEN transitions from user-editable states; PROCESSING, PREPARED, MANUAL_REVIEW, APPLIED and BOOKMARKED are not user-settable through this endpoint. A user cannot reset an APPLIED match to NEW.
12. **Partial run failures were invisible in the API/UI.** Run responses now include per-job errors and the Beast Mode page displays them.

## Database migrations added

- `V35__beast_mode_processing_claims.sql`
- `V36__link_applications_to_beast_mode_runs.sql`
- `V37__track_automatic_submission_attempts.sql`
- `V38__reserve_daily_auto_submission_capacity.sql`

These migrations have been statically inspected and YAML/source checks were run, but **they have not been applied against a live PostgreSQL database in this environment**.

## Verification performed

| Check | Result | Evidence |
|---|---|---|
| static-audit | PASS | backend endpoints: 112   frontend calls: 109 |
| api-contracts | PASS | backend endpoints: 112   frontend calls: 109 |
| python-syntax | PASS |  |
| javascript-syntax | PASS | node --check passed for 19 JavaScript/MJS files |
| typescript-syntax | PASS | Transpiled 61 TS/TSX files; 0 syntax diagnostics |
| automation-unit-tests | PASS | TAP version 13 |
| java-syntax | PASS | Parsed 341 Java sources |
| shell-syntax | PASS | bash -n passed for 5 shell scripts |
| compose-yaml | PASS | Parsed base and production Compose YAML with custom-tag-aware YAML loader; not equivalent to docker compose config. |
| frontend-build | BLOCKED | BLOCKED by missing local build dependencies/tooling. Original command output:  |
| automation-build | BLOCKED | BLOCKED by missing local build dependencies/tooling. Original command output:  |
| backend-gradle-tests | BLOCKED | BLOCKED: no Gradle wrapper in archive and no Gradle executable available. |
| docker-compose-config | BLOCKED | BLOCKED: Docker CLI/daemon unavailable. |

A Java syntax parse is not a Java compilation or JUnit run. TypeScript transpilation is not a full type-check or Vite production build. The focused automation tests execute the compiled JavaScript output of the modules used by the test suite, but not the complete automation service build.

## Not verified / release blockers

- Full Gradle compile and JUnit suite: blocked because the archive has no Gradle wrapper and this environment has no Gradle executable.
- Frontend and complete automation production builds: the build attempts are recorded in the check logs; dependency installation is not available in this environment.
- Docker Compose effective config, image builds, container startup, health checks and service-to-service communication: blocked because Docker CLI/daemon is unavailable.
- V35–V38 migration execution on fresh and upgraded PostgreSQL databases: not run.
- Redis/RabbitMQ concurrency, stale-worker recovery, and outbox failure behavior: not integration-tested against live services.
- Full browser E2E flows (registration, job discovery, tailoring, automatic referral, portal submission, follow-up, notifications, cross-user isolation): not run.
- Real employer portals, email provider delivery, CAPTCHAs, MFA, legal declarations, and AI-provider failure paths: not tested live.

## Release verdict

**Not certified for production deployment yet.** The source-level behavioral gaps listed above have been addressed, and available static/focused checks are reported individually. Production release still requires the blocked Gradle, browser, database, Docker and external-provider verification. Automatic submission deliberately stops at manual review when the portal outcome is ambiguous; this prevents duplicate applications rather than guessing.

Use the included `README.md`, migrations and regression tests. Do not treat static checks as proof of runtime correctness.
