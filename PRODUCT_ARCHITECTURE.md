# JobOS Product Architecture

## Canonical job flow

```text
Discovery → normalize → validate → deduplicate → PostgreSQL Job
   → optional ATS JobMatch → Jobs catalogue
   → saved job / application → tailored resume / cover letter
   → contact / referral / interview preparation → outcome
```

All discovery and ingestion paths should write the canonical `jobs` entity. Public/inherited jobs
and current-user-owned jobs are read through the same visibility-scoped catalog query.

## Authorization

- JWT identifies the authenticated principal.
- Jobs are visible when public or owned by the current user.
- Saved jobs, applications, resumes, contacts, notifications, discovery sources and career records
  use user-scoped repositories or explicit user-ID filters.
- Mutations that accept entity IDs must verify ownership or visible-job access.
- External application and referral actions remain human-approved unless explicitly configured.

## Frontend shell

The React router wraps protected routes in `AppShell`. It owns primary and mobile navigation,
active-route state, notification state, Admin navigation, sign-out, skip navigation and route
loading. Feature pages are lazy-loaded to reduce initial bundle size.

## Background work

- Beast Mode creates a run and transactional outbox rows together.
- A publisher sends durable outbox events to RabbitMQ.
- Resume, cover-letter and interview-coach workers use the configured retry interceptor and DLX.
- Terminal DLQ handling must recover failed claims and mark the run failed.
- Broker success is not considered user-visible completion until database state is updated.
