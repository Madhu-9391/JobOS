# JobOS advanced automation implementation

This document describes the implementation present in this source snapshot. Beast Mode is designed for full end-to-end automation when the user explicitly enables each external action in Settings. It is not a claim that third-party services are already configured or that every employer application portal is supported. The system pauses at CAPTCHA, MFA, required consent/legal declarations, unknown required questions and unsupported portals; it does not automate LinkedIn login or Easy Apply.

## Added workflows

### 1. Employee work-email discovery
- `POST /api/contacts/discover` invokes the Hunter Domain Search API for a user-supplied company and domain.
- Results are saved as contacts with the provider confidence value, source URL, and `emailVerified` flag derived from the provider's explicit verification status.
- Email addresses are not guessed from a name/domain pattern.
- Beast Mode can perform discovery when `autoDiscoverContacts` is enabled and the employer domain is known.
- Configure `HUNTER_API_KEY` (and optionally `HUNTER_BASE_URL`) in `.env`. Hunter usage is quota/credit-limited and may not remain free at higher usage.
- For ATS-hosted application URLs, configure company mappings in Settings as `Company Name=example.com`; ATS hostnames do not reveal the employer's email domain reliably.

### 2. Tailored resume upload
- Beast Mode passes the selected tailored resume PDF to the Playwright service as an attachment.
- The automation service attaches it to resume/CV file inputs when detected.
- PDF upload is capped at 8 MiB. A PDF is required for auto-submit; missing/oversized PDFs stop automatic submission.

### 3. Multi-step application forms
- The detector handles common text inputs, textareas, native selects, common ARIA comboboxes, radio buttons, checkboxes, file inputs, contenteditable fields, and matching fields inside frames.
- It navigates ordinary Next/Continue/Review steps, with a maximum of 12 steps per processing cycle. The user can continue an active session for later steps.
- Custom widgets, unusual selectors, dynamic/unlabelled fields and unsupported ATS flows may still require manual entry.
- CAPTCHA, MFA, legal declarations, consent and unresolved mandatory fields remain manual checkpoints. The system does not bypass them.

### 4. Beast Mode submissions
- Auto-submit is disabled by default and must be explicitly enabled in Settings.
- Submission also requires the employer's domain to be allow-listed and mapped. For hosted ATS URLs, the system permits only its configured known ATS hostnames after the employer-domain check.
- The daily cap is configurable (1–25; default 5) and counts confirmed applications recorded for the current UTC day. Beast Mode run history distinguishes prepared packets from submissions confirmed by the employer portal.
- The automation clicks Submit only when its checks pass, then looks for an employer-portal confirmation. If no reliable confirmation is visible, the application remains unconfirmed and is not recorded as submitted.
- CAPTCHA, MFA, unknown required questions, consent, and legal/self-identification declarations stop the flow.
- This is not universal support for all job boards or portals. Only use automation where the portal and its terms permit it. Do not bypass access controls or anti-bot checks.

### 5. Automatic referral emails
- Beast Mode can create a personalized referral draft for a matched contact.
- With `autoSendReferrals` enabled, it sends only to a provider-verified work email with confidence >= 90%.
- Sending uses configured SMTP. Referrals are tracked with a Message-ID so replies can be correlated.
- Duplicate draft/send behavior is idempotent for a given application/contact when an existing non-failed referral record is present.

### 6. Automatic follow-ups
- The daily scheduler checks application inactivity at 3, 7 and 14 days.
- It chooses the latest due threshold for a given run so an application first discovered as 14-days stale does not trigger three messages at once.
- With `autoSendFollowups` enabled, it sends only when a follow-up recipient email has been explicitly saved on that application.
- Otherwise, it creates a draft-ready timeline event and in-app notification.

### 7. Recruiter reply detection
- The optional IMAP watcher polls the configured mailbox on the configured interval (default 5 minutes).
- It matches inbound replies by `In-Reply-To`/`References` Message-ID headers; a unique recipient+subject match is used as a fallback.
- Matched replies are stored, surfaced in the application/contact UI, and generate an in-app notification. Referral status is updated to `REPLIED`.
- This snapshot configures one IMAP mailbox for the backend instance, suitable for a personal single-mailbox deployment. It is not per-user Gmail OAuth inbox synchronization.

## Configuration

Set values in your local `.env` file; do not commit it:

```dotenv
# Contact discovery (optional; API usage may consume provider credits)
HUNTER_API_KEY=
HUNTER_BASE_URL=https://api.hunter.io

# Real outbound delivery (MailHog remains the local development default)
SMTP_HOST=
SMTP_PORT=587
SMTP_USERNAME=
SMTP_PASSWORD=
SMTP_AUTH=true
SMTP_STARTTLS=true
JOBOS_EMAIL_FROM=

# Reply inbox (optional; for Gmail use an App Password with IMAP enabled)
IMAP_HOST=imap.gmail.com
IMAP_PORT=993
IMAP_USERNAME=
IMAP_PASSWORD=
IMAP_PROTOCOL=imaps
IMAP_FOLDER=INBOX
IMAP_POLL_INTERVAL_MS=300000
```

Then:
1. Start the services and let Flyway apply migrations V22 and V23.
2. Configure Hunter and real SMTP/IMAP if those capabilities are needed.
3. In Settings, configure `Company Name=company-domain.com` mappings.
4. Enable only the automation permissions you intend to use. All are off by default.
5. Add the same employer domains to the auto-submit allowlist. For ATS-hosted URLs, the employer mapping is mandatory.
6. Save a follow-up recipient on each application before enabling automatic follow-ups for it.

## Operational boundaries

- JobOS cannot guarantee discovery of every employee or every email address. Results depend on provider coverage and quotas.
- Email "verification" means the provider returned a valid status; it is not a guarantee that the recipient wants unsolicited outreach.
- SMTP acceptance does not prove delivery or reading. Open tracking is not reliable across all email clients because privacy proxies and image blocking can alter results.
- Reply detection only sees messages delivered to the configured IMAP mailbox.
- Browser sessions are in-memory and expire after approximately 10 minutes; they do not survive service restarts.
- Application success is recorded only after a recognizable confirmation is detected or a user explicitly confirms the portal succeeded.
- A portal's terms, user authorization, and local law take precedence. Do not automate a site that prohibits it.

## Verification status for this snapshot

- TypeScript/TSX syntax transpilation: 57 source files, no syntax diagnostics.
- Java parser: 260 backend Java files parsed without syntax diagnostics.
- YAML and JSON parsing: all 8 YAML and 7 JSON files parse successfully.
- Flyway: migration versions V1–V25 are unique and contiguous.
- Package manifests: frontend and automation lockfile dependency declarations match their package.json files.
- API contract checker: zero request/response contract problems.
- Full Gradle compilation, dependency-backed TypeScript type checking, migrations against a live PostgreSQL database, Docker startup, and end-to-end portal/email tests were not run because Gradle/Docker and dependency network access were unavailable. Treat this as a development patch pending full integration verification.

## Flagship Career Intelligence Orchestrator (V24–V25)

The `/career-os` control center adds a durable planning and specialist-agent layer on top of the existing JobOS modules.

- **Career orchestrator:** `POST /api/career-os/plans` creates a user-scoped plan from current resume, job-match, application and recorded-outcome data. A local-first AI planner can refine the plan; deterministic rules remain as a fallback when the AI provider is unavailable.
- **Specialist agents:** discovery coordination, opportunity scouting, match intelligence, career profile, application strategy, interview coaching, learning analysis and career strategy. `POST /api/career-os/tasks/{taskId}/execute` runs a focused AI work-product generation for the selected task and persists the output for review. These agents do not perform external submissions or send email.
- **Persistent career memory:** `GET/POST/DELETE /api/career-os/memory` stores user-controlled career goals, target roles, preferences, constraints and skills. Memory is scoped to the authenticated user and is included in planning/agent context.
- **Dynamic planning:** the AI planner sees current pipeline counts, saved memory and outcome aggregates. It must use supplied facts, and returned agent types/priorities/field lengths are allow-listed. Deterministic plans remain available if AI JSON generation fails.
- **Self-recovery:** agent task attempts are capped at three. AI-owned RUNNING tasks use execution lease tokens; a scheduled recovery process requeues stale AI leases after ten minutes and marks exhausted tasks FAILED. Manually started human tasks are not reset by the worker recovery process, and an expired worker cannot overwrite a newer retry. The recovery interval is configurable with `jobos.career-orchestrator.recovery-interval-ms` (default 120000 ms).
- **Outcome learning:** users can record POSITIVE/NEGATIVE/INTERVIEW/OFFER/REJECTED/NO_RESPONSE/FAILED/LEARNED outcomes. Aggregates are surfaced in the control center and negative outcomes influence future plan construction. This is evidence tracking and heuristic adaptation, not a trained reinforcement-learning model.
- **Unified control center:** `/career-os` exposes pipeline metrics, plans, task state, specialist outputs, memory management and outcome aggregates.

### New endpoints

- `GET /api/career-os/overview`
- `POST /api/career-os/plans` with `{ "goal": "..." }`
- `GET /api/career-os/plans` and `GET /api/career-os/plans/{runId}`
- `POST /api/career-os/tasks/{taskId}/execute`
- `POST /api/career-os/tasks/{taskId}/action` with `START`, `COMPLETE`, `BLOCK` or `CANCEL`
- `POST /api/career-os/tasks/{taskId}/outcomes`
- `GET /api/career-os/memory`, `POST /api/career-os/memory`, `DELETE /api/career-os/memory/{id}`

Flyway migration `V24__career_intelligence_orchestrator.sql` creates the run, task, memory and outcome tables. `V25__career_task_execution_leases.sql` adds safe worker execution leases. The new `/career-os` route is linked from the dashboard.

**Important implementation boundary:** this is an agentic planning and AI work-product layer, not unrestricted autonomous execution. The agents can analyze and prepare outputs; external email, application submission, legal declarations and anti-bot challenges remain outside their authority. Full end-to-end verification still requires running the backend, applying V24 against PostgreSQL, configuring the local AI provider and exercising the UI with an authenticated account.
