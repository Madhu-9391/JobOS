# JobOS — production reliability candidate

This archive is based on `JobOS-flagship-architecture-build.zip`. This report supersedes earlier release assessments. It is not a production certification.

## Changes
- Expired Beast Mode processing claims are quarantined as MANUAL_REVIEW rather than requeued. An expired worker might still be executing; this avoids automatic replay of ambiguous work. Automatic checkpoint resumption is not implemented.
- Claim completion and transient retry now use a conditional database update on user, job, run, PROCESSING state and microsecond claim timestamp. External execution checks claim ownership before application preparation and submission. Copilot-confirmed APPLIED status is preserved. These checks do not provide an atomic fence across an external portal; a task already executing when a claim expires cannot be recalled.
- Queue terminal failure and outbox publish exhaustion use conditional release of NEW claims instead of a read-modify-write that could overwrite a concurrent claim.
- Beast Mode's post-tailoring score must meet the larger of 85 and the configured ATS threshold and cannot be below the measured baseline. Resume factual accuracy and real ATS interoperability are not certified.
- Frontend lint now explicitly traverses TS/TSX. Two browser regression tests (receipt and profile upload) join the full release gate and use installed Chromium by default; their runtime results are pending.
- Offline database/object-storage snapshot scripts require writer shutdown and explicit maintenance confirmation; the restore refuses a nonempty target, rejects unsafe archive members, verifies checksums and uses a transactional PostgreSQL restore. Legacy snapshots are not accepted automatically. Object storage extraction and database restoration are not a distributed transaction. Keep the source snapshot and discard an isolated failed recovery target. No offsite encryption or live restoration drill was performed.
- A local release receipt is generated only after the disposable integration command succeeds and binds that run to a source SHA-256 fingerprint. `make prod-up` requires a matching receipt and explicit confirmation. This is a local operator guard, not a signed CI attestation; administrators can bypass it, and image tags/configuration/provider changes are not covered by the source digest.

## Executed checks
- 12 Python tests (strict Compose, archive safety, release evidence), passed.
- 18 focused Node unit tests, passed. Dependency-free TS modules were transpiled using global TypeScript with `--noCheck`; this is not a complete TypeScript type-check or build.
- Standalone Java 21 agent protocol smoke test, passed.
- Static source audit and API contract checker, no reported errors. 288 Java source files, 54 frontend TypeScript source files, 43 migrations and 125 backend API endpoints inspected by those scripts. Not runtime validation.
- Shell syntax and archive integrity checked.

## Blockers
Docker and Gradle are absent; npm registry DNS returned EAI_AGAIN. No full build, Spring tests, actual PostgreSQL claim SQL, Flyway migration, Compose runtime, browser integration, provider/portal submission, distributed load or penetration test, restore drill or live deployment ran. Updated Java regression tests are included but unexecuted. No release receipt is shipped. Cloud worker horizontal session routing, comprehensive checkpoints, interruption recovery, offsite encrypted backups, monitoring acceptance and real provider testing remain open. The existing secure desktop relay remains disabled by default pending integration/security tests. No hosting access or domain was supplied. UI redesign and independent security review were not completed.

## Release procedure
1. On a disposable Linux host with Docker Compose 2.24.4+, Python with PyYAML, Node, npm and Make, unpack a clean source archive and run `make release-check`. This creates `verification/release-evidence.json` only if the scripted checks succeed. Also run the GitHub Actions Java/PostgreSQL integration job; the local gate does not replace its database-backed tests.
2. Transfer the exact tested source and receipt to the staging host. Set up DNS, secrets and real authenticated SMTP/provider configuration. The receipt is not a security attestation.
3. Execute `JOBOS_CONFIRM_DEPLOYMENT=YES make prod-up` after reviewing staging configuration. This applies the production Compose overlay and host firewall. Use an isolated staging domain. Verify HTTPS, login, tenant isolation, database migrations, actual Beast Mode results, desktop pairing, allowed portal workflows, provider usage, cost controls, recovery, and load tests. Never use real submissions as unattended tests without authorization.
4. Promote only after the staging/security/recovery gates have passed. No claim of zero bugs or universal portal support is made.

## Offline snapshot procedure (requires planned downtime)
Use the correct Compose overlay and stop caddy, core-api, frontend, automation, minio and any other writers; retain postgres. Keep all writers stopped until completion. Set `JOBOS_SNAPSHOT_MODE=production JOBOS_CONFIRM_MAINTENANCE=YES make backup`. For development use `JOBOS_SNAPSHOT_MODE=development`. Keep the encryption key separately and encrypt the entire backup before offsite storage. Test restore on an isolated fresh target with an empty database and empty object volume, using the same encryption key: `JOBOS_SNAPSHOT_MODE=production JOBOS_CONFIRM_MAINTENANCE=YES JOBOS_CONFIRM_RESTORE=YES make restore TIMESTAMP=YYYYMMDD-HHMMSS`. Do not restore over an existing database; legacy backups require a separate reviewed migration procedure. Validate database rows, object integrity and application behavior before switching traffic. This is a manual procedure and not yet runtime tested.
