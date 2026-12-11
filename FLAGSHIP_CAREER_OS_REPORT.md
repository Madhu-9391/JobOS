# JobOS — Flagship Career Intelligence Layer

**Patch:** V1 / Career Intelligence Orchestrator  
**Base:** `jobos-advanced-automation.zip` (the latest JobOS snapshot available in the Library)  
**Migration:** `V24__career_intelligence_orchestrator.sql`

## What was added

1. **Career Orchestrator** — builds a user-scoped plan from actual resume, job-match, application and outcome records. The deterministic planner always has a fallback. An optional AI refinement step is pinned to the configured default provider; the repository default is local Ollama, so this feature does not route through a user's cloud API provider.
2. **Specialist agent runner** — eight specialist roles: discovery coordination, opportunity scouting, match intelligence, career profile, application strategy, interview coaching, learning analysis and career strategy. Running a task asks the local AI provider for a focused work product using the task, the user's saved career memory, master resume, top open matches and application pipeline. The output is persisted on the task and shown for review.
3. **Persistent career memory** — create/update/list/delete user-owned facts such as target roles, career goals, location preferences, skills and constraints. Memory is passed into plan refinement and specialist runs.
4. **Dynamic planning** — the planner considers pipeline counts, saved memory and recorded outcome aggregates. AI-produced tasks are restricted to known agent types and priorities, bounded in count and field length. Invalid or unavailable AI output falls back to deterministic tasks.
5. **Self-recovery** — AI executions have a three-attempt ceiling and a per-execution lease token. The recovery loop only requeues stale AI-owned RUNNING tasks after ten minutes; manually started human tasks are not incorrectly reset. A superseded/expired worker cannot overwrite a newer attempt. The recovery tick defaults to two minutes.
6. **Outcome tracking** — users can record positive/negative, interview, offer, rejection, no-response, failure and learning outcomes. These are visible by specialist and outcome type and influence later planning context; actual application stages such as interview rounds, offer, rejection and ghosting are also included in the observed pipeline outcomes.
7. **Unified control center** — a new React page at `/career-os`, linked from the dashboard, exposes metrics, plans, specialist task outputs, saved memory, agent roster and outcome history.

## API surface

- `GET /api/career-os/overview`
- `POST /api/career-os/plans` — optional body `{ "goal": "..." }`
- `GET /api/career-os/plans`
- `GET /api/career-os/plans/{runId}`
- `POST /api/career-os/tasks/{taskId}/execute`
- `POST /api/career-os/tasks/{taskId}/action` — `START`, `COMPLETE`, `BLOCK`, `CANCEL`
- `POST /api/career-os/tasks/{taskId}/outcomes`
- `GET /api/career-os/memory`
- `POST /api/career-os/memory`
- `DELETE /api/career-os/memory/{id}`

## Safety and cost boundaries

- Career orchestration is pinned to the default AI provider. `application.yml` defaults that provider to `ollama`; no cloud provider fallback is used for these agent calls.
- Specialist agents produce analysis and work products only. They do not submit applications, send external email, make legal declarations, or bypass CAPTCHA/MFA/anti-bot controls.
- Memory is scoped by authenticated user ID and can be deleted by the user.
- Outcome tracking is transparent feedback aggregation and heuristic adaptation. It is **not** a trained reinforcement-learning system.
- The new layer does not yet autonomously launch the existing discovery, referral-email or browser-submission workflows. Those remain separate JobOS modules and their existing permission/approval gates remain authoritative.

## Verification performed

| Check | Result |
|---|---|
| TypeScript/TSX transpilation of all frontend and automation source files | PASS — zero syntax diagnostics |
| Java parser-level syntax scan of the new backend classes and changed enum | PASS — no parser-level syntax errors |
| `scripts/check-contract.py` | PASS — zero request/response contract problems after correcting the automation-preferences request payload and recruiter-reply response typing |
| Full frontend `npm run build` | NOT VERIFIED — dependencies are unavailable in this environment; offline `npm ci` confirms required packages are not cached |
| Full backend Gradle compile | NOT VERIFIED — Gradle and a Gradle wrapper are not present, and network access is unavailable |
| Flyway V24/V25 against PostgreSQL / Docker startup / live AI run | NOT RUN — Docker and PostgreSQL are not available in this environment |

This is a substantive development implementation, not a production-readiness certification. Before relying on it, run the existing stack, apply V24, build the frontend with complete dependencies, compile the backend, and test with a real local Ollama model and authenticated account.


## Follow-up QA fixes in v1.2

- Fixed the Beast Mode listener compile error: `TailorAndApplyMessage` exposes `taskId()`, not `messageId()`.
- Added V25 execution leases so scheduled recovery cannot reset human-owned RUNNING tasks or let an expired AI worker overwrite a newer retry.
- Prevented duplicate manual START transitions on already-running tasks.
- Typed recruiter reply responses to match the repository's `List<RecruiterReply>` result and aligned the frontend response shape.
- Removed server-owned `updatedAt` from automation-preferences update payloads.
- Added the missing Opportunity Scout to the specialist-agent catalog.
- Hardened null handling for task-action requests.

Additional static checks: all 260 backend Java source files parse without syntax diagnostics; all 57 TypeScript/TSX source files transpile without syntax diagnostics; all 8 YAML files and 7 JSON files parse; all 25 Flyway migration versions are unique and contiguous; package-lock dependency declarations match package.json; and the API contract checker reports zero problems. These checks do not replace a Gradle compile, TypeScript type-check, PostgreSQL migration run, or Docker integration test.
