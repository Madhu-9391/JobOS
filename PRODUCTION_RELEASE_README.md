# JobOS production release candidate — 2026-11-29

This archive is a source-level deployment remediation, not a certified production release. Read verification/ for actual checks. Earlier reports are historical and do not establish current runtime behavior.

## Changes
Fresh Linux and Windows secret setup corrected; backend image runs tests; OAuth environment forwarded; production Compose validation and firewall invocation added to make prod-up; proxy waits for health; Docker-socket log collector disabled by default in production; backup failures propagate and restore requires validation and explicit confirmation; CI pins Gradle 8.9 and Node 22, frontend uses Node 22.

## Staging first
Use a dedicated Linux VPS with Docker Engine and Compose >=2.24.4, make, openssl, iptables and sudo. Suggested starting capacity: 8 vCPU, 16–32 GB RAM, 100 GB SSD (estimate, not load-tested). Configure DNS for a staging subdomain, restrict inbound ports to SSH from your admin IP and HTTP/HTTPS. Check subnet 172.29.240.0/24 does not overlap. Do not expose existing personal data to staging. Run CI before deploying. On fresh installations:

```sh
cp .env.example .env
chmod 600 .env
bash scripts/generate-secrets.sh .env
# edit .env: DOMAIN, SMTP credentials and optional OAuth credentials
make prod-up
make prod-ps
make prod-logs
```

For an existing installation, preserve the original encryption key and database credentials; changing credentials in .env does not rotate existing database accounts. Do not overwrite existing .env. Firewall must persist across host reboots; verify after reboot. Do not enable unsafe-docker-log-collector in production. Configure real SMTP and verify sender identity; default MailHog does not deliver real email. Set JOBOS_EMAIL_FROM in .env to a verified sender. Backups must be taken with writers quiesced for cross-store consistency, encrypted offsite, and restore-tested on a separate empty instance; the existing raw-volume backup/restore mechanism is not certified. Restore is destructive and requires JOBOS_CONFIRM_RESTORE=YES.

## Release gates still open
Full npm builds and lint, Gradle tests, Docker image pulls/builds and effective Compose validation, fresh and upgrade migration tests, registration/login, resume parsing and ATS non-regression, job discovery, Beast Mode retries and quota concurrency, browser submission receipts, provider integrations, tenant isolation, backup recovery and load/security testing. Do not promote to public production until these pass. The desktop worker is single-account and loopback-bound; a hosted API cannot directly control a user's local browser. A secure per-user local agent with outbound authenticated connectivity is a separate architecture requirement, not implemented here. Do not expose the desktop worker port publicly. No hosting account/domain access was provided and no live deployment was performed.
