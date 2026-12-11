# JobOS release checklist

## Automated CI
- [ ] Backend Gradle `clean test bootJar`
- [ ] Frontend `npm ci`, `npm run build`, `npm run lint`
- [ ] Automation `npm ci`, `npm run build`, `npm run test:unit`
- [ ] Docker Compose `config --quiet`

## Runtime / integration
- [ ] `docker compose up --build -d` succeeds from a clean checkout with a backed-up database
- [ ] Every container reaches healthy/running state; inspect logs for startup exceptions
- [ ] PostgreSQL migrations apply in order; verify schema and constraints on a disposable DB
- [ ] Restart services and verify data/session/outbox persistence
- [ ] Auth: register, verify email, login, refresh, logout, RBAC and ownership checks
- [ ] Discovery: search, deduplicate, save, filter, pagination and source attribution
- [ ] Resume: upload PDF/DOCX, parse, tailor, download, ownership and malformed-file handling
- [ ] Applications: create/update/status history, reminders and tracking pixel
- [ ] Contacts/referrals: CRUD, duplicate handling, archive, retry and failure states
- [ ] Beast Mode: schedule, outbox publish/confirm, retry, dead-letter and recovery
- [ ] Career OS: plan/task lifecycle, progress and timezone/date handling
- [ ] Copilot: session ownership, provider failure, timeout and persistence
- [ ] Notifications: persisted delivery, after-commit behavior and reconnect
- [ ] Apify, RabbitMQ, SMTP, MinIO, Ollama/cloud AI integration tests
- [ ] Playwright end-to-end suite across core journeys
- [ ] Security review: SSRF/DNS rebinding, secrets, CORS/CSRF, upload limits, rate limits, authorization and audit logs
- [ ] Responsive UI, keyboard accessibility, error/empty/loading states and browser console
- [ ] Load test critical APIs; record p50/p95, error rate, saturation and recovery
- [ ] Backup and restore drill

## Release rule
No unchecked critical runtime, security, data-integrity or build item may be waived merely to claim 100%.
