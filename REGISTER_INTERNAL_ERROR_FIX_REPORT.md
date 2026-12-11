# JobOS Registration INTERNAL_ERROR — Focused Fix

## User-observed symptom
`POST /api/auth/register` returned HTTP 500 with:
`errorCode=INTERNAL_ERROR`, `path=/api/auth/register`, and no field errors.

The response body intentionally hides the underlying exception. The exact runtime cause cannot be proven from the response alone; the backend stack trace at the matching timestamp is required.

## Defects found in the audited source

### 1. Non-null JSONB entity field initialized to null
- Migration V1 defines `users.beast_mode_config` as `JSONB NOT NULL DEFAULT '{}'::jsonb`.
- `User` mapped the same column but initialized `beastModeConfig` to `null`.
- Registration builds a `User` without setting that property.
- Hibernate may include the mapped column in the INSERT and bind SQL NULL; the database default does not apply when an explicit NULL is inserted.
- This can cause a PostgreSQL not-null violation during registration.

**Fix:** initialize the entity and Lombok builder default to an empty JSON object and mark the JPA column `nullable=false`, matching the migration.

### 2. Verification email failure could mark registration transaction rollback-only
- `AuthService.register()` called `EmailVerificationService.sendVerificationEmail()` inside a try/catch.
- `sendVerificationEmail()` is itself `@Transactional` and called `EmailService.send()`.
- If SMTP/MailHog throws, the runtime exception exits the inner transactional Spring proxy before being caught by `AuthService`.
- Spring can mark the shared transaction rollback-only. Catching the exception outside the proxy does not reliably clear that marker, and commit can fail with `UnexpectedRollbackException`.
- This makes registration depend on SMTP being available, despite the code intending email delivery to be best-effort.

**Fix:** catch `EmailService.EmailSendException` inside `EmailVerificationService.sendVerificationEmail()` before it exits its transactional proxy. The account and verification token can commit; the user can request another verification email.

## Verification status
- Source-level patch applied.
- Confirmed migration V1's `beast_mode_config` column is `NOT NULL DEFAULT '{}'::jsonb`.
- Confirmed registration does not explicitly set the JSON field, so the entity default is required.
- Confirmed the mail-send exception was previously caught only by the outer service.
- ZIP integrity checked after packaging.

A full Gradle build, database insert test, SMTP outage test, and Docker integration test were not executable in this environment. The response body alone does not prove which of the two defects triggered the reported incident. If the 500 persists, capture:
`docker compose logs --since=30m core-api`
and share the stack trace around the request timestamp.
