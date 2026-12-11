# JobOS Phase 3 — Contacts, Referrals and Workflow Consistency

**Date:** November 20, 2026  
**Source:** `jobos-flagship-phase2.zip` (latest available corrected source in this session)  
**Status:** Development phase completed at source level; dependency-backed and runtime verification remains outstanding.

## Summary

This phase completes part of the outstanding CRM/referral workflow and fixes a misleading delivery state. It does not claim the full JobOS flagship release is complete.

## Implemented

### Contacts lifecycle

- Added contact editing through `PUT /api/contacts/{contactId}`.
- Added soft archiving through `DELETE /api/contacts/{contactId}`; this marks `is_active=false` rather than physically deleting the contact.
- Added Flyway migration `V30__contact_lifecycle_and_archiving.sql` with `is_active`, `updated_at` and an owner/active/created index.
- Active contact lists and company matching now exclude archived contacts.
- Account export and dashboard contact totals use active contacts only.
- Re-discovering a previously archived Hunter contact reactivates the same record rather than creating a second visible contact.
- Editing a provider-verified email clears `email_verified`; a manually changed address is marked `USER_PROVIDED` and is not falsely treated as provider-verified.
- Added duplicate active-email checks, normalization and DTO length constraints.
- Contacts UI now supports add, company filter, edit and archive. The archive confirmation explains that existing referral history is retained.
- A contact without an email cannot be selected for a referral draft from the application drawer.

### Referral delivery correctness

- Referral send UI now respects the status returned by the backend. A `FAILED` status is shown as a failure, not a green “sent” message.
- Failed drafts remain available for retry; successful statuses close the draft editor and refresh referral/dashboard/contact queries.
- `ReferralEmailService` and `OutboundEmailService` use `noRollbackFor=EmailSendException` at the appropriate transactional boundaries so the expected SMTP failure can be caught and the referral `FAILED` state persisted. Unexpected database/programming errors are no longer swallowed by a broad `catch (Exception)`.
- Email logs no longer include recipient address or subject, and provider error text is not returned from email delivery.
- Optional Hunter discovery errors no longer echo upstream exception text, which may contain a query-string API token.

### Regression coverage added

- `ContactServiceTest`: normalization, duplicate active email rejection, verification invalidation after email change, soft archive, active-only query and ownership/archived-contact protection.
- `ReferralEmailServiceTest`: SMTP failure yields a persisted `FAILED` referral state and does not report success.
- `automation/tests/module-flow.e2e.mjs`: added browser workflow for contact edit/archive and PostgreSQL checks proving the archived row and referral history remain present.

## Key files changed

- `backend/core-api/src/main/resources/db/migration/V30__contact_lifecycle_and_archiving.sql`
- `backend/core-api/src/main/java/com/jobos/referral/entity/Contact.java`
- `backend/core-api/src/main/java/com/jobos/referral/repository/ContactRepository.java`
- `backend/core-api/src/main/java/com/jobos/referral/service/ContactService.java`
- `backend/core-api/src/main/java/com/jobos/referral/service/EmployeeEmailDiscoveryService.java`
- `backend/core-api/src/main/java/com/jobos/referral/service/ReferralEmailService.java`
- `backend/core-api/src/main/java/com/jobos/referral/controller/ContactController.java`
- `backend/core-api/src/main/java/com/jobos/referral/dto/AddContactRequest.java`
- `backend/core-api/src/main/java/com/jobos/emailtracking/service/OutboundEmailService.java`
- `backend/core-api/src/main/java/com/jobos/common/email/EmailService.java`
- `backend/core-api/src/main/java/com/jobos/analytics/service/AnalyticsService.java`
- `backend/core-api/src/main/java/com/jobos/account/service/AccountService.java`
- `frontend/src/api/referrals.ts`
- `frontend/src/pages/Contacts.tsx`
- `frontend/src/pages/Applications.tsx`
- `backend/core-api/src/test/java/com/jobos/referral/ContactServiceTest.java`
- `backend/core-api/src/test/java/com/jobos/referral/ReferralEmailServiceTest.java`
- `backend/core-api/src/test/java/com/jobos/analytics/AnalyticsServiceTest.java`
- `automation/tests/module-flow.e2e.mjs`

## Validation actually executed

- `python scripts/audit-static.py`: 270 backend Java source files, 51 frontend TS/TSX files, 30 migrations and 8 JSON files; 0 reported static errors.
- `python scripts/check-contract.py`: 109 backend endpoints, 106 frontend API calls, 0 detected contract problems. Three backend endpoints are intentionally not directly called by the current frontend scanner: Career OS plans GET, tracking pixel GET, auth refresh POST.
- Java compiler parser (`JavacTask.parse`): 320 Java main and test source files parsed; 0 syntax errors. This does not perform dependency-backed type checking or compilation.
- TypeScript parser: 59 TS/TSX source files parsed; 0 syntax diagnostics. This is syntax parsing, not a full TypeScript project typecheck.
- `node --check`: all 5 automation E2E `.mjs` scripts passed syntax checks.
- `python -m py_compile scripts/*.py`: passed.
- `bash -n` for all `scripts/*.sh`: passed.
- ZIP integrity and package hygiene are checked during final packaging.

## Not executed

- Gradle/JUnit tests (Gradle and wrapper unavailable here).
- `npm ci`, frontend `tsc -b` and Vite production build (dependency installation timed out; partial `node_modules` was removed from the worktree and excluded from the package).
- Automation dependency install/build and actual Playwright browser E2E.
- Flyway migration V30 against a live PostgreSQL instance and Hibernate schema validation.
- Docker Compose config/build/start and service restart.
- Live Hunter, SMTP, Apify, RabbitMQ, Ollama, Redis and MinIO tests.

## Remaining known limitations

- Contacts use soft archive; there is not yet an archive-management/restore UI.
- The optional Hunter integration still requires the user's own API key and may consume paid quota.
- A provider-verified address becomes unverified when manually edited, as required. Reverification requires a supported provider check.
- Email status `SENT` means accepted by configured SMTP transport; it does not prove recipient delivery or reading.
- Application follow-up and referral email delivery are external side effects. End-to-end mail provider tests are still needed.
- This phase does not complete the remaining Resume, Beast Mode, Career OS, Coach, Copilot and full release-validation requirements.

## Release decision

**Development phase only. Not flagship-ready.** Source-level static, API-contract and syntax checks passed. The regression tests were added but not executed. Live database, Docker and browser verification remain required.

## Phase 3 continued — Resume upload integrity and repeat-safe tailoring (November 20, 2026)

### Resume file intake
- File extraction now checks the content signature for PDF and DOCX instead of trusting only the filename extension.
- TXT files must be valid UTF-8 and cannot contain NUL/binary data. A UTF-8 BOM is removed safely.
- Extracted file text must be between 50 and 50,000 characters, matching the pasted-text upload contract. Files remain limited to 10 MB.
- PDF password-protection receives a clear error. Parser-level exception details are logged server-side by class and no longer passed to the user.
- Added `ResumeFileTextExtractionServiceTest` for valid UTF-8, BOM, invalid encoding, binary data, extension spoofing, unsupported extensions, size and extracted-text bounds.

### Repeat-safe tailoring and artifact retrieval
- Removed automatic tailoring from the `/tailor/:jobId` page mount. Opening or refreshing the page no longer silently triggers another expensive AI run or creates another resume version.
- Existing active tailored versions are loaded from version history after refresh; a new version requires an explicit user action.
- Added an owner-checked `GET /api/resumes/{resumeId}/download?format=pdf|docx` endpoint that creates a fresh short-lived signed URL for persisted artifacts.
- Added regression tests for unsupported formats, foreign-user access, missing artifacts and storage URL failure.
- Added `resume-tailor-refresh.e2e.mjs` to the automation E2E command so a page refresh is checked for accidental repeat generation.

### Additional validation coverage
- Re-ran static audit and API contract checks after these changes.
- Java and TypeScript syntax checks, Node E2E-script syntax, Python compilation and shell syntax checks pass; current counts are recorded in the release register/report.
- Gradle/JUnit, npm typecheck/build, Playwright execution, PostgreSQL migration and Docker integration remain unavailable in this runtime and are not marked passed.

## Consolidated latest source checks after the Resume changes

- `python scripts/audit-static.py`: 110 backend endpoint methods, 107 frontend API calls, 0 detected contract problems; 272 Java production sources, 51 frontend TS/TSX sources, 30 migrations and 8 JSON files; 0 reported static errors.
- `python scripts/check-contract.py`: 110 backend endpoints, 107 frontend calls, 0 problems. Three server endpoints are not direct frontend API calls by design: career plans GET, email tracking pixel GET and auth refresh POST.
- Java compiler parser (`JavacTask.parse`): 324 production and test Java source files parsed, 0 syntax errors. This is not dependency-backed compilation.
- TypeScript parser: 59 TypeScript/TSX files parsed, 0 syntax diagnostics. This is not `tsc -b` or a Vite build.
- `node --check`: all 6 automation E2E scripts passed syntax checks; the E2E command now includes `resume-tailor-refresh.e2e.mjs`.
- `python -m py_compile scripts/*.py`: passed.
- `bash -n` all `scripts/*.sh`: passed.
- All JSON files parsed; automation E2E package script includes the new refresh regression.
- Migration numbering is continuous from V1 through V30.

The dependency-backed and live integration limitations listed above remain unchanged.

## Phase 3 continued — Beast Mode outbox delivery reliability (November 20, 2026)

### Outbox publishing
- Added Flyway migration `V31__beast_mode_outbox_publish_recovery.sql` with `dead_lettered_at`.
- Enabled correlated RabbitMQ publisher confirms, publisher returns and mandatory routing in Spring configuration.
- The outbox publisher now waits for broker confirmation before setting `published_at`.
- Unroutable messages and negative confirms are treated as delivery failures.
- Publishing retries use bounded exponential backoff and stop after 8 attempts.
- A permanently undeliverable item is marked dead-lettered, its matching job claim is released (only if still claimed by that run and still NEW), and the originating Beast Mode run is marked FAILED with a persisted error entry. The job can be picked up by a later user-triggered run.
- When the broker is unavailable or a confirm times out, the publisher exits the current batch after saving the failed event so the remaining outbox row locks are released for the next scheduler tick.

### Regression coverage added
- `BeastModeOutboxPublisherTest` verifies the event is not marked published until the broker confirms it.
- The terminal failure test verifies bounded retries, dead-letter marking, job-claim release and persisted failed run state.
- JUnit tests were added but could not be executed here because Gradle is unavailable.

## Phase 3 continued — Career OS task lifecycle and Beast Mode publisher hardening (November 20, 2026)

### Career OS task lifecycle
- Added migration `V32__career_task_manual_progress_state.sql` with a distinct `IN_PROGRESS` state for human-owned tasks.
- Existing `RUNNING` tasks without an `execution_token` are migrated to `IN_PROGRESS`. Previously, those manually started tasks were excluded from lease recovery and could remain stuck as `RUNNING` indefinitely.
- Specialist execution continues to use `RUNNING` plus an execution token; manual progress is now distinct and is not treated as a live AI worker lease.
- The active-task metric and plan lifecycle aggregation now include `IN_PROGRESS`.
- Task status transitions are constrained by allowed source states. Completing/cancelling a task clears any execution token so a late specialist response cannot overwrite the user's terminal action.
- Parent plan state and completion timestamp are refreshed immediately after a user task action instead of waiting for the scheduled recovery tick.
- Career OS UI labels `IN_PROGRESS` clearly and hides actions that are invalid for the current state.
- Added `CareerIntelligenceServiceTest` for manual-start state, parent-run aggregation, and invalid repeated start. Extended `module-flow.e2e.mjs` to verify manual progress persistence and completion through the API and PostgreSQL.

### Beast Mode publisher refinements
- The outbox query limits each locked publication batch to five events to limit database lock duration while waiting for broker confirms.
- After the first failed publication attempt the publisher saves retry/dead-letter state and exits the transaction batch, allowing remaining rows to be considered on the next scheduled tick.
- Added a negative publisher-confirm regression test; a broker NACK must not mark the event published.

## Consolidated latest source validation (after V32)

- `python scripts/audit-static.py`: 272 production Java sources, 51 frontend TS/TSX files, 32 Flyway migrations and 8 JSON files; 0 reported static errors.
- `python scripts/check-contract.py`: 110 backend endpoints, 107 frontend API calls, 0 detected contract problems. Three backend-only endpoints remain intentional/indirect: career plan list, email tracking pixel and auth refresh.
- Java compiler parser (`JavacTask.parse`): 326 production and test Java files parsed; 0 syntax errors. This is syntax parsing, not dependency-backed Java compilation.
- TypeScript parser (`transpileModule`): 58 frontend/automation TypeScript and TSX files parsed; 0 syntax diagnostics. This is syntax parsing, not a full `tsc -b` project build.
- `node --check`: all six automation Playwright E2E scripts passed JavaScript syntax checks; this does not execute the browser workflows.
- `python -m py_compile scripts/*.py`: passed.
- `bash -n` for all `scripts/*.sh`: passed.

## Not executed / still release blockers

- Gradle/JUnit suite, including new V30–V32 regression tests: not executed; Gradle and a wrapper are unavailable here.
- Frontend `npm ci`, full typecheck and Vite production build: not executed; dependency installation is unavailable in this environment.
- Automation TypeScript dependency-backed build and Playwright browser execution: not executed.
- PostgreSQL application of V30–V32 and Hibernate schema validation: not executed.
- Docker Compose config/build/start, RabbitMQ confirms/returns, service health/restart, MinIO signed downloads and real external providers: not executed.
- Manual Career OS `IN_PROGRESS` behavior and Beast Mode outbox confirm/retry remain source-level changes with regression tests added, not runtime-verified here.

**Release decision:** Phase 3 is a source-level implementation milestone. JobOS is not declared flagship-ready until dependency-backed builds, database migrations, Docker startup, and critical browser journeys pass in the user's environment.

## Phase 3 continued — notification durability, task progress and contact uniqueness (November 20, 2026)

### Notifications
- Notification rows are persisted in the caller's database transaction first. The real-time STOMP push is registered for `afterCommit`, so a WebSocket failure cannot roll back the durable notification.
- WebSocket delivery is explicitly best-effort; offline users still retrieve persisted notifications from the notification list endpoint.
- Notification bell now exposes list/count load errors, retry, per-item read and mark-all-read failure feedback rather than silently treating a failed request as an empty list.
- Added `NotificationServiceTest` proving that the row is saved before the callback, the push does not run before commit, and a socket exception does not escape the after-commit callback.

### Career OS task lifecycle
- Manual task start now uses `IN_PROGRESS`, separate from agent-execution `RUNNING` (which is guarded by an execution lease token).
- V32 migrates legacy manually-started `RUNNING` tasks with no token to `IN_PROGRESS` and expands the check constraint.
- User task transitions validate the source state and refresh parent run status/completion timestamp inside the same transaction.
- UI shows IN PROGRESS accurately and exposes only valid completion/block actions.
- Added service regression tests and extended module E2E assertions for persisted task state and parent run progression.

### Contact duplicate concurrency
- V33 normalizes active email identity with `LOWER(BTRIM(email))` and creates a partial unique index per user, preventing concurrent duplicate active contacts even when the service-level pre-check races.
- The migration keeps the contact with most referral history (then verified/confidence/recency tie-breakers) and soft-archives other duplicate active rows. Existing referral foreign keys are preserved.
- Hunter re-discovery prefers an already-active record before considering an archived historical record, avoiding accidental reactivation of a second duplicate.
- Global exception handling maps the named unique-index violation to HTTP 409 `CONTACT_ALREADY_EXISTS` with a safe user-facing message.
- Added handler regression tests for service and database unique-index conflicts.

## Phase 3 continued — Apify Store actor search (November 20, 2026)

- Added authenticated `GET /api/discovery/actors/search` backed by each user's own encrypted Apify token and rate limiting.
- Added plain-language Apify Store search in Discovery. Users can search terms such as "Naukri jobs India", inspect publisher/title/description/verification/ratings/reviews/usage/pricing and open the Actor Store page before selecting an Actor.
- Selecting an Actor runs the existing owner-scoped inspection flow and loads the published input schema where available. No Actor is automatically selected, saved or executed.
- JobOS caps Store search results at 20. The implementation consumes the current `/v2/store?search=...` `data.items` envelope and reads rating/review fields from `stats`, without offset pagination or `sortBy` assumptions. Apify announced the new Store search backend and response changes effective November 15, 2026; see Apify's [change log](https://apify.com/change-log/apify-store-api) and [Store API reference](https://docs.apify.com/api/v2/store-get).
- Added local HTTP-server regression tests for query encoding, current response fields, malformed Store items, token header isolation, bounded result limits and invalid query rejection. Store links are accepted only when HTTPS and hosted on `apify.com` or `www.apify.com`; unsafe/malformed URLs are omitted.

## Consolidated source-level validation after Phase 3 continuation

- `python scripts/audit-static.py`: 272 Java production files, 51 frontend TS/TSX files, 33 migrations, 8 JSON files; 0 reported static errors.
- `python scripts/check-contract.py`: 111 backend endpoints, 108 frontend API calls, 0 detected contract problems. Three endpoints are not direct frontend API calls: Career OS plans GET, email tracking pixel GET and auth refresh POST.
- Java compiler parser (`JavacTask.parse`): 328 production and test Java files parsed; 0 syntax errors. This is syntax parsing only, not dependency-backed compilation.
- TypeScript parser (`transpileModule`): 58 frontend/automation TS/TSX files parsed; 0 syntax diagnostics. This is syntax transpilation, not `tsc -b` or a Vite build.
- `node --check`: all 6 automation `.mjs` scripts passed syntax checks; this does not execute browser workflows.
- During final review, corrected the notification after-commit callback to capture the saved entity in an effectively-final local variable. Java syntax parsing was rerun afterward; dependency-backed compilation remains unexecuted.
- `python -m py_compile scripts/*.py`: passed.
- `bash -n` for all `scripts/*.sh`: passed.
- All 8 JSON files and 8 YAML files parsed successfully.

## Still not executed / not release-certified

- Gradle/JUnit suite and actual Java dependency-backed compilation.
- `npm ci`, frontend type check and Vite production build.
- Automation dependency install/build and Playwright browser execution.
- PostgreSQL application of Flyway V29–V33, Hibernate schema validation, and migration rollback/recovery rehearsal.
- Docker Compose build/start/health/restart and persistent-volume verification.
- Live Apify Store search/Actor execution, RabbitMQ confirms/retries, SMTP delivery, Ollama/cloud AI, Redis and MinIO integrations.

## Phase 3 release decision

**Phase 3 source implementation is complete for the changes documented above, but JobOS is not a flagship-ready release.** Structural checks pass. Regression tests are added but not run. Live services, real database migrations, full builds, Playwright E2E and failure recovery remain mandatory acceptance gates.
