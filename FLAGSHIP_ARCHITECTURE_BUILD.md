# JobOS flagship architecture build

This release extends the existing modular Spring Boot architecture instead of replacing it. This document supersedes older verification reports for the changes in this build.

## Implemented changes
- Repaired duplicate and incorrectly nested production Compose keys; strict YAML regression checks now gate deployment and CI.
- Bounded browser session admission; concurrent commands against a session are rejected, failed launches release capacity, screenshots are bounded.
- Database compare-and-set submission attempt protection, and profile-sync sessions cannot mark applications submitted.
- Optional outbound desktop browser relay: per-device opaque credentials, account-scoped authorization, PostgreSQL command state and session routing, encrypted transient payloads, expiry and revocation. Delivered commands are never automatically replayed. An uncertain external submission requires human reconciliation. This is not exactly-once execution across external portals.
- Settings pairing UI and visible Chrome/Edge worker launcher; no inbound desktop port exposed. The agent uses a dedicated browser profile and does not expose a generic shell or remote keystroke API. One active device per user; local results are device-reported, not independently attested.
- Beast Mode uses configured ATS threshold when rechecking eligibility, checks run ownership and job deadline/visibility, and preserves defaults for missing config fields. Terminal queue failure no longer deliberately resets processing or completed jobs. Full distributed lease fencing remains outstanding.
- CI adds PostgreSQL-backed test configuration and strict Compose checks. Existing AI and provider adapters and ATS baseline comparison are retained, not certified or rewritten.

## Verified locally
See verification/architecture-source-checks.txt, architecture-unit-tests.txt and architecture-java-smoke.txt. 18 focused Node tests, 3 Compose tests and standalone Java protocol smoke checks passed. The Node tests were built using global TypeScript for dependency-free modules only. Source audits are structural checks, not compilation or runtime proof.

## Release gates and limitations
Docker, Gradle, PostgreSQL and npm dependency downloads were unavailable here. Full frontend/backend/worker builds, Flyway upgrade, actual Spring/agent/browser integration, real provider and portal tests, multi-tenant security and performance tests are not verified. Local agent disabled by default. The relay is synchronous with bounded waits (150 seconds); cloud browser sessions still live in a worker process and do not have distributed routing. Horizontal scale, full crash fencing, offsite restore tests and production monitoring need runtime validation. The desktop host does not inherit the cloud firewall. Do not expose to public users before security and integration checks pass.

## Staging instructions
On a disposable Linux checkout with Docker Compose, Node, npm, Python and Make installed:

```sh
sudo apt-get install -y python3-yaml
make release-check
```

Run the GitHub Actions backend and integration gates as well. On a separate staging host, configure DNS and the required secrets:

```sh
cp .env.example .env
chmod 600 .env
bash scripts/generate-secrets.sh .env
nano .env
make prod-up
make prod-ps
make prod-logs
```

Set DOMAIN, SMTP and provider credentials. Once staging security gates pass, set JOBOS_LOCAL_AGENT_ENABLED=true in .env and recreate the service using make prod-up. Pair an agent in Settings using your own account, and on your desktop checkout run:

```sh
cd automation
npm ci
npm run build
node desktop-agent.mjs
```

Enter the HTTPS JobOS origin, account ID, device token and browser when prompted. Keep the token private. Stop the agent and revoke it from Settings if no longer needed. After restart, reconnect using the token. Validate application confirmation, interrupted runs, expired commands and account isolation using test accounts and supported portals before enabling public access.
