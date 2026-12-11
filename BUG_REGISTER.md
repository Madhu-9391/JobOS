# JobOS Bug Register

| Area | Severity | Bug/root cause | Fix | Verification |
|---|---|---|---|---|
| Jobs catalog | Critical | Catalog only returned ATS matches, hiding unscored persisted jobs | Added unscored visible-job query and canonical paged catalog | Browser + PostgreSQL workflow passed before later source changes |
| Catalog search | Critical | Null search bound as `bytea` in PostgreSQL `lower(...)` predicate | Bind empty-string sentinel and normalize search | Browser workflow passed |
| Saved jobs | High | No independent durable save-state entity | Added V27 saved_jobs table and API/UI save state | Browser workflow passed |
| Applications | High | Could be created against inaccessible jobs | Added visible-job validation | Unit/browser workflow passed |
| Analytics | High | Prepared applications could have null `appliedAt` | Updated analytics null handling | Unit regression passed |
| Apify preview | Critical | Nested `description.full` was not extracted by older mapper | Generic recursive field detection and explicit skip diagnostics | Targeted tests passed |
| Ollama extraction | High | Octet-stream JSON could fail Spring converter | Explicit text-body JSON decoding and sanitized timeouts | Unit/health checks passed |
| Beast Mode | High | Terminal RabbitMQ failure left RUNNING state and claimed match | Added DLQ recovery, terminal failed state and retry UI | Added unit regression; latest Docker rerun blocked |
| Frontend shell | Medium | Duplicate headers and inconsistent navigation | Added shared protected route shell | Frontend build and prior browser flow passed |
| SPA navigation | Medium | Internal navigation used full reload in links/notifications | Replaced with React Router navigation | Frontend build passed |
| Bundle | Medium | 880 kB monolithic frontend chunk | Added route-level lazy loading | Initial chunk reduced to 371.54 kB |

## Phase 2 additions — November 20, 2026

| Area | Severity | Bug/root cause | Fix | Verification |
|---|---|---|---|---|
| Apify setup | High | Users had to guess Actor input fields and JSON; no schema discovery endpoint | Added owner-scoped Actor inspection, example input, latest build schema and dynamic form for supported scalar/enum/boolean/primitive-array fields | Local HTTP tests added; contract/static/syntax checks passed; live Apify unverified |
| One-off discovery | High | Import action was blocked unless recurring source schedule was enabled | Permit a manual import after successful preview and portal acknowledgement without enabling a schedule | Service regression tests added; not executed under Gradle |
| Resume/Application references | Critical | Application create/prepared/external-submission accepted resume IDs without proving ownership/job relation | Validate resume belongs to current user; tailored resume must match selected job; job lookups scoped to visible jobs across dependent services | Regression tests added; not run under Gradle |
| Referral association | Critical | Referral drafts/sends could be associated with an application for a different job or foreign owner | Validate contact and application ownership and job relationship; constrain subject/body lengths | Regression tests added; not run under Gradle or live SMTP |
| Resume compiler | High | Waiting for compiler process before draining stdout/stderr PIPE could deadlock if pipe buffer filled | Redirect merged output to temporary log, enforce timeout, tail bounded logs and clean temp directory | Java syntax parse passed; compiler binaries not available/run |
| Copilot session owner | High | Session ownership was held in an in-memory API map and was lost on core API restart | Persist owner/job/resume/status/expiry metadata in PostgreSQL V29 | Registry regression tests added; live migration/JUnit not run |
| Copilot submission | High | Submission outcome and application tracker could diverge or duplicate on repeated confirmation | Transactional/idempotent terminal session update with application + job-match update | Regression tests added; JUnit not run |
| Copilot stale session | Medium | Automation browser context can expire/restart while core API retains stale state | Mark stale/404/410 sessions expired and expose a restart action; retain terminal summary for 30 days | Service tests added; Playwright/browser restart E2E not run |
| Automation startup | Medium | Browser remained open if initial page navigation failed before session registration | Close Chromium on session initialization failure; return safe, actionable automation errors | TypeScript syntax passed; runtime browser test not run |

## Remaining blockers

- Full Gradle and JUnit run, including V29 Hibernate/Flyway integration.
- `npm ci`, frontend typecheck and Vite production build; automation `npm ci` and build.
- Docker Compose build/start/health/restart verification.
- Full browser-backed user journeys and real external integrations.
- Finish Discovery as a fully guided no-code experience; current dynamic schema form still requires users to choose/paste an Actor Store URL and uses advanced JSON for complex schemas.
- Complete and verify entire resume, application, contacts/referral, Beast Mode, Career OS, Coach and notification journeys against a live database and services.

## Phase 3 additions — November 20, 2026

| Area | Severity | Bug/root cause | Fix | Verification |
|---|---|---|---|---|
| Contacts | High | Users could add/list contacts but not edit or remove them without deleting history out of band | Added edit API/UI and soft archive with V30 `is_active`/`updated_at`; related queries use active contacts | Static/API/syntax passed; JUnit and Playwright added, not run |
| Contacts data integrity | High | Editing a Hunter-verified email could retain the old verification claim | Any changed email clears verification and is marked USER_PROVIDED | Regression test added; not run under Gradle |
| Contacts duplicates | Medium | Manual add/update did not reject a duplicate active email | Normalize email and check active contacts before save | Regression test added; database-backed race test not run |
| Referral status UI | High | Backend returned a FAILED referral record but frontend always displayed “Referral request sent” | Render delivery status returned by API; failed drafts remain retryable | TypeScript syntax passed; browser/SMTP test not run |
| Referral transaction | High | Expected SMTP exception could mark shared transaction rollback-only before FAILED status was saved | `noRollbackFor=EmailSendException` at outbound/referral boundaries; catch only expected send exception | Regression test added; transaction/JUnit test not run |
| Email logging | Medium | Email logs contained recipient and subject; upstream error text could reveal credential-bearing URLs | Redact recipient/subject and return generic provider errors | Source inspection/static checks; runtime log review not run |
| Contact discovery | High | Hunter provider exception text could echo request URL including API token | Return a generic provider-unavailable message and log only domain + exception class | Static/syntax checks passed; live Hunter call not run |

| Resume upload | High | File endpoint previously trusted filename extension, accepted binary/invalid TXT content and allowed extracted text size to diverge from pasted-resume bounds | Verify PDF/ZIP signatures, strict UTF-8, reject NUL/binary text, enforce 50–50,000 extracted chars and return safe parser errors | Regression tests added; JUnit not run |
| Resume tailoring UI | High | `/tailor/:jobId` automatically invoked tailoring on mount; refreshing could create another version and re-run expensive AI/compiler work | Tailoring is now an explicit user action; existing active version is loaded from history after refresh | Playwright regression script added to E2E command; not executed |
| Resume artifacts | Medium | Download URLs existed only in the one-time tailoring response; after refresh the saved version could not request a fresh URL | Added owner-checked PDF/DOCX presigned-link endpoint for saved tailored versions | Service regression tests added; JUnit/object storage integration not run |
| Beast Mode outbox | Critical | Outbox marked events published immediately after `convertAndSend` without broker confirmation; a missing route or broker issue could lose work after the DB row was marked published | Enable correlated confirms/mandatory returns; wait for ACK and detect unroutable messages before marking published | Publisher regression tests added; live RabbitMQ/JUnit not run |
| Beast Mode outbox | High | Publisher retries could continue indefinitely and hold a claimed job unavailable forever | V31 dead-letter marker, max 8 attempts with backoff, release only matching NEW job claim, persist failed run reason | Regression test added; migration and RabbitMQ runtime not run |
| Resume upload | High | Uploaded file type and extracted content weren't consistently validated before AI processing | Signature/encoding validation and same 50–50,000 character bounds as paste upload | Regression tests added; JUnit not run |
| Resume tailoring UI | High | Page mount automatically reran tailoring on refresh, creating unnecessary versions and AI costs | Generation is explicit; current active version loads from version history | E2E regression added; browser not run |
| Resume artifact download | Medium | Existing versions only returned signed URLs on generation; refresh could lose a valid link | Owner-checked download endpoint generates fresh short-lived URL | Service tests added; JUnit/MinIO not run |
| Career OS | High | Manual “Mark in progress” wrote `RUNNING` without an execution lease token; the stale-worker recovery query only considered `RUNNING` rows with a token, so manually started tasks could remain stuck indefinitely | Added `IN_PROGRESS` manual state in V32, migrate legacy `RUNNING` rows without tokens, update active-task/run aggregation and enforce allowed transitions; clear token on user terminal action | Service regression tests and API/SQL E2E assertions added; not executed under Gradle/Playwright |
| Career OS | Medium | Parent plan status was refreshed only by periodic recovery after user actions | Refresh parent run state and completion timestamp transactionally after every task transition | Source/static checks passed; live SQL/Playwright not run |
| Beast Mode outbox | High | Publisher held up to 25 row locks while waiting for broker confirmation; failures could continue through the locked batch | Reduce batch to 5 and stop at first failed publish after persisting retry state | Static checks passed; RabbitMQ runtime not run |
| Beast Mode outbox | Medium | Negative broker confirmation path lacked a dedicated regression test | Added NACK test proving the event is not marked published | JUnit test added, not executed |

## Phase 3 continued — additional root causes addressed (November 20, 2026)

| Area | Severity | Bug/root cause | Fix | Verification |
|---|---|---|---|---|
| Notifications | High | WebSocket push happened inside the notification transaction; socket failure could roll back durable notification | Persist first; STOMP push is best-effort after transaction commit | Regression test added; JUnit/WebSocket runtime not run |
| Notification bell | Medium | List/count/read failures were hidden or became unhandled promise rejections | Added visible load/read errors, retry and awaited query refresh | TypeScript syntax passed; browser test not run |
| Career OS | High | Manually started tasks used RUNNING without execution lease and could be stuck outside stale-lease recovery | V32 + IN_PROGRESS manual state, validated transitions and immediate parent run aggregation | Static/Java syntax passed; JUnit/DB E2E not run |
| Contacts uniqueness | High | Application-level duplicate email check was race-prone under concurrent create/Hunter imports | V33 case/whitespace-insensitive partial unique index; duplicates soft-archived preserving referrals; HTTP 409 classification | Static checks passed; live migration/concurrency test not run |
| Apify Discovery UX | Medium | Users had to obtain an Actor Store URL/ID outside JobOS | Added authenticated Apify Store search and explicit Actor selection followed by existing schema inspection | Local HTTP regression tests added; JUnit/live Store API not run |
| Notification callback compile issue | High | Reassigned entity local was captured by after-commit lambda and was not effectively final | Callback captures immutable savedNotification reference | Java syntax parser passed; full Gradle compile not available |
