# JobOS implementation patch notes

This patch builds on the uploaded JobOS source tree. It focuses on correctness and connecting existing workflows, rather than claiming that every product idea is complete.

## Changes included

### 1. Truthful application lifecycle
- Added `PREPARED` as a distinct application stage and job-match state.
- Beast Mode now creates a prepared application packet, not a falsely submitted application.
- A prepared packet does not receive `applied_at`.
- Application records move to `APPLIED` only after the Copilot receives a recognizable employer-portal confirmation or the signed-in user explicitly confirms submission.
- Changing a tracked application stage to `APPLIED` sets `applied_at` if it was previously empty.
- Beast Mode labels and counters now say packets prepared, not submitted applications.

### 2. Reliable Beast Mode work dispatch
- Added a transactional outbox table and publisher. Candidate claims and their queue messages are committed together, reducing lost jobs between the database and RabbitMQ.
- Added a per-user row lock and cross-run UTC-day preparation cap.
- Added idempotent processing checks in the resume-tailoring listener.
- Empty Beast Mode runs are now completed immediately and notify the user instead of remaining in `RUNNING` forever.
- The UI polls while a run is active.

### 3. Automatic job scoring
- Added a scheduled per-user scoring pass for newly ingested, visible jobs.
- Manual ingestion and manual job entry trigger scoring for the signed-in user.
- ATS keyword ratios now return zero when the job description contains no extracted required/preferred keywords. This avoids incorrectly granting full keyword points for an empty denominator.

### 4. Apify discovery execution
- Added real actor execution, bounded polling, dataset pagination, preview validation, import and run history.
- Discovery sources run on their configured minimum interval after a successful preview and user enablement.
- Imported jobs are automatically scored for the source owner.
- Only one active run per source is allowed; a database partial unique index closes the concurrent-request race.
- Stale active runs left by a hard worker/container stop are marked timed out so the source can run again.
- Expanded the run-status column to fit the preview status text.
- Added a Discovery UI for connecting the user's own Apify token, configuring sources, previewing, enabling, running and viewing usage.

**Cost note:** Apify actors are not guaranteed to be free. JobOS uses the user's own Apify account and displays returned run cost; paid actors or usage can incur charges. The built-in Greenhouse, Lever and Ashby connectors remain separate.

### 5. Custom LaTeX resume template
- Added private per-user storage for uploaded `.tex` templates.
- Added validation for file type, size, document structure, required placeholders and a denylist of unsafe TeX commands.
- Added authenticated GET/POST/DELETE endpoints that return metadata only, not raw template source.
- Tailored resume generation now populates the user's uploaded template when configured, otherwise it uses the built-in template.
- Added upload/remove controls to the Resume page.

Required placeholders:
- `{{FULL_NAME}}`
- `{{CONTACT_LINE}}`
- `{{SUMMARY}}`
- `{{SKILLS}}`
- `{{EXPERIENCE}}`
- `{{EDUCATION}}`

Use a trusted template. Compilation of user-supplied TeX is still a security-sensitive operation and should remain isolated in a hardened worker before public multi-user deployment.

### 6. Application Copilot correctness
- Added a clear error when a job has no application URL.
- Copilot uses a selected tailored resume only when it belongs to the authenticated user and the selected job.
- Form answers now receive the job description as prompt context.
- Select elements use Playwright `selectOption` rather than text `fill`.
- External submission is recorded as submitted only after recognizable confirmation. Otherwise the state remains `SUBMISSION_UNVERIFIED` and asks the user to verify on the employer portal.
- File uploads, consent checkboxes, CAPTCHA and MFA remain deliberate human-review steps.

### 7. Follow-up reminders
- Follow-up generation excludes prepared-only, offer, rejected and ghosted records.
- A generated follow-up draft creates a persisted notification and pushes it over the existing WebSocket notification channel.
- Follow-up emails are drafts; the user must review/edit and explicitly send.

### 8. SMTP configuration
- Docker and Spring configuration now accept SMTP host, port, username, password, auth and STARTTLS settings via environment variables.
- MailHog remains the default local development mail sink. Configure a real SMTP provider to send to real recipients.

## Important remaining limitations

These are intentionally not represented as complete features:

- Built-in public job-board connectors remain Greenhouse, Lever and Ashby. Other discovery requires a user-configured Apify actor or an additional compliant integration.
- Automated discovery of employees' private work emails/referral contacts is not included. The referral module still works from contacts the user enters or imports. Do not fabricate contact emails or confidence scores.
- The ATS score is JobOS's own heuristic/LLM-assisted relevance score, not a score certified by a commercial ATS, and a result of 85 cannot be guaranteed. Scores depend on the quality of the resume, job description and local model.
- Beast Mode prepares resumes, cover letters, application answers and referral drafts. It does not silently submit to third-party career portals. Copilot can assist with supported forms, and submission status must be verified. Platform terms, account security, CAPTCHA and MFA still apply.
- Browser automation sessions and their ownership map are in memory and do not survive a service restart or support multiple automation replicas. A Redis-backed browser-session registry is needed before horizontal scaling.
- Copilot does not yet automatically upload the tailored PDF, handle every widget, or complete arbitrary multi-page career forms.
- Email opens/replies are not reliable evidence of a human response. Open tracking can be blocked by email clients; inbound reply sync is not implemented.
- Real SMTP and external Apify use can incur costs. The app can run locally with open-source components and Ollama, but external integrations are subject to their providers' pricing and terms.

## Database migrations
New migrations are included:
- `V19__limit_active_discovery_runs.sql`
- `V20__user_latex_templates.sql`
- `V21__expand_discovery_run_status_length.sql`

Back up your PostgreSQL database before applying migrations.

## Validation status
- Source-level checks and targeted inspection were performed.
- A complete backend build/test run was not possible in this environment because the repository does not include a Gradle wrapper and Gradle is not installed.
- A frontend TypeScript build was attempted but could not run to completion because React, Axios, TanStack Query and other package dependencies are not installed in the environment. No successful build is being claimed.
- Docker is unavailable in this environment, so the complete Compose stack was not started.

Treat this as a patched development snapshot that needs builds, integration tests and a security review before production deployment.

## Phase 3 — Contacts lifecycle and referral delivery correctness (November 20, 2026)

### Contacts
- Added edit (`PUT /api/contacts/{contactId}`) and soft archive (`DELETE /api/contacts/{contactId}`) actions.
- Added Flyway V30 (`is_active`, `updated_at`, active-owner index).
- Active list/company-match, analytics and exports now exclude archived contacts.
- Archiving preserves referral history; a Hunter rediscovery can reactivate the existing record.
- Editing an email clears provider verification and changes the source to `USER_PROVIDED`.
- Added input bounds, email normalization and duplicate active-email checks.
- Contacts UI has company filtering, edit and archive actions; archived referral records are retained.

### Referral delivery
- The Application drawer now displays the backend's actual referral status. A `FAILED` result is no longer shown as a successful send.
- Failed referral drafts remain open for retry; successful sends refresh referral/dashboard/contact queries.
- Narrowed the send failure catch to `EmailSendException` and set `noRollbackFor` in the outbound/referral transaction boundaries so an expected SMTP error can persist `FAILED` without swallowing unrelated database/programming failures.
- Removed recipient/subject values from email logs and stopped echoing raw Hunter provider exception text.
- Contacts without an email are disabled in the referral-contact selector with a clear explanation.

### Tests and validation
- Added ContactService and ReferralEmailService regression tests.
- Extended the module-flow Playwright test to edit/archive a contact and verify that the archived row and referral history remain in PostgreSQL.
- Static/API/syntax gates pass; full Gradle, npm, Docker, Flyway and browser runtime tests remain unexecuted in this environment. See `PHASE3_COMPLETION_REPORT.md`.

## Phase 3 continued — Resume workflow
- Hardened PDF/DOCX/TXT upload validation using file signatures, strict UTF-8 decoding, binary NUL rejection, extracted-text bounds and safe parser errors.
- Added resume-upload regression tests.
- Removed automatic resume tailoring on TailoredResume page mount so refreshes do not create unintended new versions.
- Existing active tailored version now loads through version history; generation is explicitly user-triggered.
- Added owner-checked fresh PDF/DOCX download-link endpoint for previously persisted tailored artifacts.
- Added download-link service tests and a Playwright regression script for refresh behavior; script is included in automation `test:e2e`.

### Beast Mode outbox delivery
- RabbitMQ publishing now requires correlated publisher confirmation and mandatory routing before outbox `published_at` is set.
- Outbox attempts use bounded exponential backoff and dead-letter after eight unconfirmed attempts.
- The terminal failure path records the error on the Beast Mode run and releases the corresponding still-NEW job claim for a later manual run.
- Added V31 migration and outbox publisher regression tests for confirm and terminal-failure behavior.

## Phase 3 continuation — Career OS and Beast Mode (November 20, 2026)

- Career OS: introduced explicit `IN_PROGRESS` for manually started tasks; migrated legacy `RUNNING` rows with no execution lease token; updated the UI badge, active-task counts and parent run lifecycle; restricted actions to valid source states; parent plan state now updates immediately after user action.
- Beast Mode: publisher confirm batch reduced to five locked rows; stop processing a batch after the first failed send; added negative-confirm regression coverage.
- Tests added: CareerIntelligenceServiceTest, a career-task state persistence segment in `module-flow.e2e.mjs`, and a negative RabbitMQ publisher-confirm test.
- Validation after V32: static audit, API contract check, Java syntax parser, TypeScript syntax parser, E2E script syntax, Python compilation and shell syntax all passed. Full Gradle/npm/Docker/PostgreSQL/Playwright runtime validation was not available.

## Phase 3 continuation — November 20, 2026

- Notifications now persist in the active DB transaction and push over WebSocket only after commit. Offline/socket failure cannot erase the durable notification.
- Notification bell surfaces load and read failures with retry/recovery behavior.
- Career OS manual task progress uses the explicit IN_PROGRESS state and parent runs update transactionally; V32 repairs legacy manually RUNNING rows without execution leases.
- V33 enforces one active contact per user/email using normalized email and a partial unique index. Existing duplicates are soft-archived while referral history is retained; concurrent violations return a friendly 409.
- Discovery now searches the authenticated user's Apify Store account context using plain-language queries. Results show source metadata and pricing, require user selection, then use existing Actor inspection/schema forms; no Actor is auto-run.
- Added local Apify Store search HTTP tests and regression tests for notification after-commit delivery, task transitions and contact conflicts. Store links are restricted to HTTPS Apify domains.
- Fixed notification after-commit callback to capture the saved entity in an effectively-final variable. This issue was caught during final source review; dependency-backed Java compilation still needs to run.
- Structural checks passed: 111 backend endpoints / 108 frontend calls / 0 contract issues; 272 production Java sources; 328 total Java source/test files parsed; 58 TypeScript/TSX files syntax-transpiled; 33 migrations; 8 JSON and 8 YAML; 6 Node E2E scripts syntax-checked; Python and shell syntax checks passed.
- Full Gradle/JUnit, npm builds, PostgreSQL migration application, Docker startup, Playwright and external integration tests remain unexecuted.
