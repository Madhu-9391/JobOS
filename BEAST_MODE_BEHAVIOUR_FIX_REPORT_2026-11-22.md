# JobOS Beast Mode Behaviour Fix Report

Date: 22 November 2026
Source of truth: `jobos-uploaded-source-audited-fixed.zip` from this conversation

## Product decision applied

Beast Mode is a full end-to-end automation pipeline. It must not be described as prepare-only. External side effects remain individually opt-in in Settings so they are authorized deliberately:

- `autoDiscoverContacts`: allow contact discovery through the configured provider.
- `autoSendReferrals`: automatically send only to provider-verified work emails with confidence >= 90%.
- `autoSendFollowups`: automatically send follow-ups only to a recipient explicitly saved on the application.
- `autoSubmitApplications`: permit submission on supported employer portals only after employer-domain allowlist and daily-cap checks.

CAPTCHA, MFA, required consent/legal declarations, unknown required answers and unsupported ATS forms remain manual checkpoints. LinkedIn login/Easy Apply automation and bypassing anti-bot controls remain unsupported. These are safety boundaries, not a prepare-only policy.

## Confirmed fixes

### BG-01 — application submission policy conflict
- Updated README, current feature documentation and job-discovery docs to describe the actual full opt-in automation policy.
- Removed contradictory statements claiming Beast Mode never submits applications or never sends referrals.
- Clarified that standalone interactive Copilot sessions still require a user action, while Beast Mode may request auto-submit when policy checks pass.
- Kept the existing allowlist, daily cap, employer-hosted/known-ATS checks and browser-form safety checks.

### BG-02 — referral/follow-up email policy conflict
- Updated product documentation: referral and follow-up emails can be sent automatically when their dedicated permissions are enabled.
- Referral auto-send still requires provider verification and >= 90% confidence.
- Follow-up auto-send still requires an explicitly saved recipient on that application.
- Draft-only/manual review remains the behavior when the corresponding send permission is off.

### BG-03 — Beast Mode settings were not reloaded
- Added authenticated `GET /api/beast-mode/config` returning enabled state, ATS threshold and daily packet cap.
- Added frontend `fetchBeastModeSettings()` and hydrate the Beast Mode controls from persisted account values.
- Prevent Enable/Disable from overwriting settings while configuration is loading or could not be fetched.
- Invalidate the settings query after Enable/Disable so the displayed state is authoritative.
- Clarified the two distinct quality/cap rules: the configured threshold filters the existing job-match score; a separate 85+ tailored-resume quality gate remains in the agent.

### BG-04 — duplicate Settings error
- Removed the duplicate automation-save error message.
- Disabled the save action until existing automation preferences have loaded, preventing a failed initial fetch from being overwritten with local defaults.
- Clarified that Beast Mode automation permissions are individually opt-in.

### Run-history correctness
- Added `applications_submitted` with Flyway migration V34.
- Increment the value only when the automation service returns `SUBMITTED` (portal confirmation).
- Added the value to the run API response and frontend history display, distinguishing prepared packets from confirmed submissions.
- Reworded completion notification so it no longer claims that applications were not submitted when auto-submit is enabled.

## Regression tests added

- `BeastModeControllerTest`: saved configuration is returned; missing/legacy config uses defaults.
- `AutomationPreferencesServiceTest`: opt-in defaults off; mapped/allow-listed ATS can pass; unmapped and unapproved destinations are blocked; daily cap is enforced.
- `ResumeTailorAgentListenerTest`: full pipeline requests auto-submit, records a portal-confirmed submission, and auto-sends a referral only for a verified high-confidence contact.
- `FollowUpReminderServiceTest`: an explicitly enabled follow-up is sent to the recipient saved on the application.

These Java/JUnit tests were added but were not executed in this environment because there is no Gradle executable or Gradle wrapper in the supplied project.

## Verification performed

- Static repository audit: **0 errors**; 275 production Java sources, 51 TypeScript/TSX files and 34 Flyway migrations inspected by the repository script.
- API contract check: **0 contract problems** across 112 backend endpoints and 109 frontend API calls; 0 backend response fields ignored by the frontend types.
- TypeScript syntax/transpilation: **52 files, 0 diagnostics**. This is not a full `tsc -b` or Vite production build.
- Java syntax parsing: **338 Java production/test sources parsed**, no syntax parse failures. This is not Java type-checking or test execution.
- Automation focused unit tests: **10/10 passed** after compiling the three test-targeted TypeScript modules using the installed global TypeScript compiler.
- Automation browser-test JS syntax checks: passed.
- Documentation consistency scan for the old prepare-only/never-submit wording: no contradictory statements found in the current README, implementation guide, proposals and Beast Mode Java code.

## Not verified / release blockers

- Full Gradle compile and JUnit suite, including the new Java regression tests.
- Frontend dependency-backed typecheck, lint and production build.
- Full automation-service build (only focused modules were compiled).
- PostgreSQL applying and validating Flyway V34.
- Docker Compose merge, image builds, container startup and health checks.
- Browser E2E flows against real service containers.
- Live SMTP delivery, Hunter discovery, and submissions against real ATS portals.

## Release verdict

The identified Beast Mode policy/UI defects have been corrected in source and regression tests have been added. The implementation is **not certified production-ready** until the Java tests, frontend production build, Flyway migration and Docker/browser end-to-end journeys pass in a complete environment.
