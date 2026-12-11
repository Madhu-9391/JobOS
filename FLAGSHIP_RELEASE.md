# Flagship candidate — production hardening

This is an incremental source-level hardening release, NOT a production certification. Source: JobOS-production-release-candidate.zip. No live deployment was performed.

## Changes
- Production Compose removes all base host port publications except Caddy; development MailHog is opt-in. Real SMTP credentials required; production preflight rejects local SMTP, wrong public origin, nonsecure cookies, external automation URLs and unexpected published ports. STARTTLS on 587 is the supported configuration for this release.
- Reduced application logging to INFO in production; added proxy security headers; disabled Express signature.
- Browser firewall now denies new host-directed connections as well as restricted forwarded traffic. Must be exercised on target Linux Docker host; do not treat as verified network isolation.
- Backup checksums and restore checksum validation. Backups remain sensitive, local and not transactionally coordinated across DB and object storage. Offsite encryption and recovery drill still required. Legacy snapshots require manual validation.
- Added disposable integration gate and CI job; full existing browser E2E suite, unit tests, builds and Compose boot. Never run the destructive test gate on a production host. It requires network access, Docker, Node, Python and sufficient capacity for local models.

## Staging
1. On a disposable Linux runner with Docker Compose >=2.24.4, Node 22, Python 3, run `make release-check` from a fresh checkout without .env. Resolve all failures; this gate has not passed in the authoring environment.
2. On a separate staging VPS, copy .env.example to .env, chmod 600, generate secrets and configure a real staging DNS domain and authenticated SMTP port 587 with verified sender. Run `make prod-up`. Use `make prod-ps` and `make prod-logs`.
3. Verify login/session/email delivery, resume generation, ATS non-regression, Beast Mode recovery, real application receipts, two-account isolation, firewall, HTTPS, backup restore and load. Do not expose public production until these pass.

## Architecture gaps
Existing cloud worker runs isolated browser contexts, with no automatic reuse of local Chrome sessions. Existing desktop worker is single-owner, loopback-only and uses a dedicated profile, not the current open browser. It does not implement outbound multi-tenant agent pairing, per-device credentials, durable job leasing or reconnect. This release deliberately disallows external worker URLs in public production rather than exposing a shared token. Secure local agent remains unimplemented. No new discovery/contact integrations were built. No real third-party submission tests or full ATS guarantees were established. No claim of bug-free functionality.
