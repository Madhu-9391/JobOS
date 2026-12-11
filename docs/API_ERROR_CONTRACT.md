# JobOS API error contract

All HTTP API errors use the same JSON shape, including errors produced by Spring MVC and the Spring Security filter chain:

```json
{
  "errorCode": "VALIDATION_FAILED",
  "message": "Please correct the highlighted fields and try again.",
  "timestamp": "2026-11-17T15:05:03Z",
  "path": "/api/example",
  "fieldErrors": [{ "field": "email", "message": "must be a well-formed email address" }],
  "correlationId": "uuid"
}
```

## Rules

- `errorCode` is a stable machine-readable identifier. Clients should not branch on the human message.
- `message` is safe for display and must not contain stack traces, SQL, tokens, passwords, raw provider responses, or internal hostnames.
- `fieldErrors` contains field-level validation feedback and is empty for non-validation errors.
- `correlationId` is returned for support diagnostics. Unexpected server failures are logged with the same ID and full server-side exception details.
- Expected client and dependency failures use specific HTTP statuses and actionable messages. Unknown server failures remain intentionally non-specific to avoid disclosing implementation details.
- The frontend reads messages through `frontend/src/api/errors.ts`; components should use `apiErrorMessage` rather than parsing Axios responses independently.

## Failure classes

- Request validation / malformed input: `400`
- Authentication / authorization: `401` / `403`
- Missing resource: `404`
- Duplicate or conflicting state: `409`
- Rate limits: `429`
- Database, Redis, email, object storage, and broker outages: `503`
- AI / external provider failures: `502` or `504`
- Unexpected application defects: `500` with a support reference ID

Never return exception messages directly from an unclassified exception. Only use application-authored, reviewed messages for known error types.
