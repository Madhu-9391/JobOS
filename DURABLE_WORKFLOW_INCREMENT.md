# Durable workflow increment (independent implementation)

Based on JobOS-workflow-remediation.zip. No reference repository code imported. The existing RabbitMQ/outbox architecture is retained; Temporal, Skyvern, Browser Use and LiteLLM are not installed.

Changes:
- V45 persistent milestone history, unique per run/job/attempt/stage; insert scoped to current processing claim.
- Account-filtered history endpoint and expandable Beast Mode history panel (latest 500 entries, polling when running and expanded).
- Protected execution exceptions no longer intentionally requeue external work. Database guard prevents returning a fenced claim to NEW even if acknowledgment of the fence was lost. Confirmed applications remain applied; other protected failures require reconciliation. Preparation before the fence retains the existing retry mechanism. This is milestone history, not a replay engine.
- Stalled/failed navigation, 12-step navigation limit, failed required-field or checkbox inspection, and absent submit control prevent automatic submission in detectAndFillForm.
- Added JUnit protected-failure test, extended controlled Beast Mode preparation integration test to inspect history and cross-account isolation, added navigation fixture browser test and included it in release-check.

Executed: 12 Python regression tests and 18 existing focused Node tests (using TypeScript transpilation, not a full typecheck); static audit and route check; 67 TS syntax/transpilation checks; Compose source checks. Full release-check stopped at Missing docker. New JUnit and browser integration tests not run. Migration and UI runtime not verified. No actual employer or recruiter contacted.

Remaining: resumable per-stage activity engine and independent workers, migration integration, richer browser reasoning and portal-specific adapters, provider cost controls/fallback validation, immutable resume facts, full E2E and staging certification. Existing AI provider chain already supports configured user-provider routing; no new AI gateway in this increment. The timeline is intentionally bounded, not a complete event sourcing solution. Existing verification files from earlier releases are historical only.
