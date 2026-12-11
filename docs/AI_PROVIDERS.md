# AI providers — bring your own key

JobOS runs on a local model (Ollama) by default. A user can add their own API keys for cloud
providers so the AI features use stronger models. This document is the reference for how that
works, what it protects, how to operate it, and what has and has not been verified.

## Using it

1. **Settings → AI providers.** Pick a provider, paste its API key, tick the consent box (it names
   the provider and says your resume and job details will be sent to it), and choose *Add provider*.
2. Choose *Test*. JobOS sends one tiny request on the provider's cheapest model and tells you
   whether the key works. Testing is limited to 10 per hour.
3. Optional: set a **model override** for a provider (it then always uses that model instead of
   letting JobOS choose), **pin a preferred provider** for a task, or **switch cloud use off**
   to keep everything local without deleting your keys.

Supported providers: OpenAI, Claude (Anthropic), Gemini (Google), Groq, DeepSeek, Together AI,
OpenRouter. Each user holds at most one key per provider.

## How JobOS picks a model

Every AI call names a **task** and a **user**. For that pair the hub builds one ordered chain and
walks it until something answers:

1. the user's own cloud models for the task, **best first, then progressively lower**;
2. the local model (and any operator-configured fallback for it).

Only providers the user has added **and left enabled** take part, and only while their cloud
switch is on. A user with a single provider gets that provider's models; a user with all of them
gets a chain that spans every provider.

### Tiers and tasks

Each provider has a ladder of models by tier — **flagship**, **balanced**, **fast** — and each
task names the tier it *starts* at plus a provider preference order. The chain is that tier across
the user's providers, then the next tier down, capped at `max-cloud-attempts` (default 4) cloud
models before the local one.

| Task | Starts at | Provider order |
|---|---|---|
| Resume tailoring, cover letters | flagship | Claude, OpenAI, Gemini, DeepSeek, Together, Groq, OpenRouter |
| Referral drafts, career coach | balanced | Claude, OpenAI, Gemini, DeepSeek, Together, Groq, OpenRouter |
| Interview prep | balanced | OpenAI, Claude, Gemini, DeepSeek, Together, Groq, OpenRouter |
| Reading an uploaded resume | balanced | OpenAI, Gemini, Claude, DeepSeek, Together, Groq, OpenRouter |
| Job keyword analysis | fast | Gemini, OpenAI, Claude, Groq, DeepSeek, Together, OpenRouter |
| Follow-up drafts | fast | OpenAI, Gemini, Claude, Groq, DeepSeek, Together, OpenRouter |
| Embeddings | — | never uses the cloud (see Privacy) |

Writing an employer will read starts at the top tier; light, frequent work starts at a fast model
so nobody pays flagship prices for it.

| Provider | Flagship | Balanced | Fast |
|---|---|---|---|
| OpenAI | gpt-5 | gpt-5-mini | gpt-5-nano |
| Claude | claude-opus-5-5 | claude-sonnet-5-5 | claude-haiku-4-5-20251001 |
| Gemini | gemini-2.5-pro | gemini-2.5-flash | gemini-2.5-flash-lite |
| Groq | — | llama-3.3-70b-versatile | llama-3.1-8b-instant |
| DeepSeek | — | deepseek-chat | — |
| Together AI | — | meta-llama/Llama-3.3-70B-Instruct-Turbo | meta-llama/Llama-3.1-8B-Instruct-Turbo |
| OpenRouter | — | openrouter/auto | — |

> **Verify these.** Which provider suits which task, and the model ids above, are judgement calls
> and have **not** been checked against the live providers. Both are plain configuration (see
> below). A wrong or retired model id degrades gracefully — that call fails fast and the chain
> moves on — but it should be corrected. The Claude ids come from this deployment's own model list;
> the OpenAI and Gemini ids are from memory.

A provider with nothing at or below a task's starting tier (DeepSeek on a light task, say) still
serves it with its closest higher model rather than being ignored.

### Examples

| User has | Task | Chain, in order |
|---|---|---|
| Claude + OpenAI + Gemini | Resume tailoring | claude-opus-5-5 → gpt-5 → gemini-2.5-pro → claude-sonnet-5-5 → local |
| Only OpenAI | Resume tailoring | gpt-5 → gpt-5-mini → gpt-5-nano → local |
| Claude + OpenAI + Gemini | Job keyword analysis | gemini-2.5-flash-lite → gpt-5-nano → claude-haiku-4-5-20251001 → local |
| Nothing | anything | local |

### What happens when a call fails

| Failure | Meaning | What the chain does |
|---|---|---|
| `AUTH` (HTTP 401/403) | bad or revoked key | abandon **that provider's** remaining models |
| `RATE_LIMIT` (HTTP 402/429) | rate limited or out of quota | abandon that provider |
| `UNREACHABLE` | host not reachable | abandon that provider |
| `MODEL_UNAVAILABLE` (HTTP 404) | model missing, or this key can't use it | try the next lower model |
| `TIMEOUT`, `PROVIDER_ERROR` (5xx), `INVALID_REQUEST` (400) | overloaded or rejected | try the next model |
| `TRUNCATED` | JSON reply cut off by the output limit | try the next model — half an answer is never accepted |
| `BAD_RESPONSE` | empty, blocked, or not JSON | try the next model |

A lower tier of a provider that is down or rejecting your key would only fail the same way, which
is why those failures skip the provider. If everything fails the call ends on the local model; if
that fails too, the **last** error is thrown with all earlier ones attached.

A user-set model override replaces that provider's whole ladder with that single model. A pinned
provider for a task is simply tried first; the rest of the chain still applies behind it.

## Privacy and security

**What leaves the machine.** Only while the user's cloud switch is on, and only to providers the
user added, the text a feature needs the model to read — for example a resume and a job
description. Nothing is sent otherwise.

**Consent.** Adding a provider requires an explicit consent flag (the API refuses without it).
Adding the *first* provider turns cloud use on, because that consent is the opt-in. The user can
turn it off later without deleting keys, and adding another provider afterwards never turns it
back on.

**Embeddings never leave.** The vector column is 768-dimensional and tied to the local model, so
embeddings are pinned to it, cannot be pinned elsewhere, and never consult the user's providers.

**Keys at rest.** Encrypted with AES-256-GCM, a fresh random 12-byte nonce each time, and the
user id and provider bound in as authenticated data — so a ciphertext copied to another user's row
or provider will not decrypt. The master key is `JOBOS_ENCRYPTION_KEY` (base64 of 32 random
bytes); the application refuses to start with the placeholder value. Only the last four characters
are ever kept in the clear, for display.

**Keys in use.** Decrypted only at the moment of a call, once per provider per call, held in a
short-lived object, never cached, never logged. Error messages are scrubbed of the key and of
anything key-shaped, and raw provider responses are never surfaced. Keys travel only in the
provider's own header (never in a URL, body or another provider's request).

**Network safety.** Providers live at fixed endpoints; users supply keys, never URLs, so the server
cannot be pointed at internal hosts. Redirects are never followed, responses are capped at 8 MB,
keys must be printable ASCII (no whitespace or control characters) and model ids id-like — both
end up in headers or a URL path.

**Access control.** Every `/api/ai` endpoint requires authentication. The acting user is always
taken from the authenticated principal, never from the request, and every lookup is scoped to
that user: another user's provider simply looks like it doesn't exist (404).

**No echo.** Responses never contain a key, encrypted or not. Validation errors report the field
and message but never the rejected value. Nothing logs request bodies.

**Lifecycle.** A user's stored keys are deleted when they delete their account **and** when an
admin disables it; re-enabling the account does not bring them back.

**Audit.** The `audit_logs` table records what changed, never values: `AI_PROVIDER_ADDED`,
`AI_PROVIDER_UPDATED` (with which fields), `AI_PROVIDER_REMOVED`, `AI_PROVIDER_TESTED` (with the
result), `AI_PROVIDERS_PURGED`, `AI_CLOUD_ENABLED`, `AI_CLOUD_DISABLED`, `AI_ROUTING_PINNED`,
`AI_ROUTING_CLEARED`.

```sql
SELECT created_at, action, metadata FROM audit_logs
WHERE user_id = '<user id>' AND action LIKE 'AI_%' ORDER BY created_at DESC;
```

**Cost.** Calls are billed to the user's own account with the provider. A connection test uses the
provider's cheapest model and a one-word answer, and is limited to 10 per user per hour.

## HTTP API

All under `/api/ai`, all authenticated.

| Method and path | Body | Returns |
|---|---|---|
| `GET /providers` | — | the caller's providers |
| `POST /providers` | `{providerType, apiKey, defaultModel?, cloudConsent}` | 201, the provider |
| `PATCH /providers/{providerId}` | `{apiKey?, defaultModel?, enabled?}` — null leaves a field alone; `defaultModel: ""` clears the override | the provider |
| `DELETE /providers/{providerId}` | — | 204 |
| `POST /providers/{providerId}/test` | — | `{status: OK\|FAILED, message, model, testedAt}` |
| `GET /settings` | — | `{cloudEnabled}` |
| `PUT /settings/cloud` | `{enabled}` | `{cloudEnabled}` |
| `GET /routing` | — | every routable task with its pinned provider, if any |
| `PUT /routing` | `{task, providerId}` — null `providerId` clears the pin | the task's routing |

A provider looks like `{id, providerType, keyLast4, defaultModel, enabled, cloudConsentAt,
lastTestStatus, lastTestedAt, createdAt}` — there is deliberately no key field. A failed test is a
normal answer, not an error: the call succeeds and reports `FAILED` with a message that is safe to
show.

| Error code | HTTP | When |
|---|---|---|
| `CLOUD_CONSENT_REQUIRED` | 400 | adding a provider without `cloudConsent: true` |
| `INVALID_API_KEY` | 400 | shorter than 8 characters, or not printable ASCII |
| `INVALID_MODEL` | 400 | a model id with characters other than letters, digits and `._:/-` |
| `PROVIDER_ALREADY_EXISTS` | 409 | the user already has a key for that provider |
| `PROVIDER_NOT_FOUND` | 404 | no such provider — or it belongs to someone else |
| `TASK_NOT_ROUTABLE` | 400 | pinning a task that always runs locally (embeddings) |
| `TOO_MANY_ATTEMPTS` | 429 | more than 10 connection tests in an hour |

## Configuration

```yaml
jobos:
  security:
    encryption-key: ${JOBOS_ENCRYPTION_KEY}   # required; base64 of 32 random bytes (scripts/generate-secrets.sh makes one)
  ai:
    default-provider: ollama                  # the local provider
    cloud:
      endpoints: {}                           # operator-only base-URL override, keyed by lowercase type, e.g. openai: https://gateway.example/v1
      max-output-tokens: 8192                 # sent to providers that require a cap; too low truncates long JSON
      timeout-seconds: 120
    catalog:
      max-cloud-attempts: 4                   # cloud models tried per call before the local model (1-10)
      models: {}                              # merge over the defaults, e.g. models.openai.flagship: gpt-5
      tasks: {}                               # replace a task's rule, e.g. tasks.resume_tailoring.tier: balanced
                                              #   and tasks.resume_tailoring.providers: [gemini, openai]
```

Typos in `catalog` (an unknown provider, tier or task, a malformed model id, an out-of-range
attempt count) stop the application at startup rather than being silently ignored. The default
endpoints are written from the providers' public documentation and have not been verified live.

## Operations

**The encryption key.** `scripts/generate-secrets.sh` creates `JOBOS_ENCRYPTION_KEY` in `.env`. Treat
it like a database password. Changing or losing it does not break the application: stored keys
simply become unreadable, the chain skips those providers, and *Test* reports "The stored key could
not be read - please re-enter it". Users re-enter their keys. There is **no rotation tool yet**
(the `key_version` column is reserved for one).

**Backups.** A database dump contains the keys only as ciphertext, so it is safe on its own — and
useless without the matching `JOBOS_ENCRYPTION_KEY`. Keep a copy of `.env` somewhere safe, but not
next to the dump, which would defeat the encryption. When restoring on a new machine, use the same
key.

**Monitoring.** AI call counts, latency and token usage are exported to Prometheus by provider and
task; the Grafana overview has the AI panels.

## Troubleshooting

| Message (from *Test*) | Likely cause |
|---|---|
| authentication failed - check the API key (HTTP 401) | wrong, revoked or mis-pasted key |
| rate limited or out of quota (HTTP 429 / 402) | no credit left, or provider throttling |
| model not found or not available to this key (HTTP 404) | the model id is wrong or retired, or the key's plan can't use it — set a model override or fix `catalog.models` |
| rejected the request (HTTP 400) | the provider disliked something in the request, often the model id |
| timed out / could not be reached | network problem or provider outage; raise `timeout-seconds` if models are slow |
| returned a non-JSON response | a gateway or proxy in front of the provider answered instead |
| reply hit the output limit before the JSON finished | raise `jobos.ai.cloud.max-output-tokens` |
| request blocked (SAFETY) | Gemini declined the content |
| The stored key could not be read - please re-enter it | `JOBOS_ENCRYPTION_KEY` changed since the key was saved |

## First-run check

Unit tests cannot show that the pieces work together in the real application. After `make up`, run:

```
./scripts/smoke-ai-providers.sh          # BASE_URL=http://localhost:8080 by default; SKIP_NETWORK=1 to avoid contacting a provider
```

It registers two throw-away users, adds a fake key, and exercises every endpoint: authentication,
validation and clean error statuses (400/405, never 500), encryption and the new tables, ownership
between users, the privacy switch, model overrides and per-task preferences. Its one network step
sends the fake key to the real provider, which rejects it, so a "failed" test result is the expected
outcome. It exits 0 when everything passes, 1 when something fails and 2 when the stack is not
reachable; on failure it prints what it got, which is exactly what to send back for a fix. Afterwards
you can confirm the audit trail was written:

```sql
SELECT action, metadata FROM audit_logs WHERE action LIKE 'AI_%' ORDER BY created_at DESC LIMIT 12;
```

## Verification status

What ran: the provider service, encryption, the three adapters (22 tests over real HTTP against a
local server), the model catalog, the hub's chain behaviour, the connection tester, pins, the
Redis limiter, the controller (called directly) and one end-to-end test wiring the real hub,
resolver, service, cipher and adapters against local stand-in providers — compiled and run with
real `javac` and Lombok. The front end passes `tsc`, ESLint and the production build, and the
Settings component was server-rendered in five states and asserted on.

What did **not** run, so please treat it as unproven:

- any call to a live provider (no keys or network access here);
- the full Gradle build, and the Mockito-based tests (they type-check against stand-in signatures
  but were not executed);
- Spring MVC routing, JSON binding and the security filter chain (the controller is called
  directly);
- the Settings UI in a browser — layout, click flows and real network round-trips (the smoke script covers the API, not the screen);
- the Flyway migrations against a real Postgres, and Hibernate's schema validation.

Known limitations: no key rotation tool; two simultaneous attempts to add the same provider could
produce a database error instead of a clean 409 (the UI disables the button while a request is in
flight); no streaming; cloud providers do not serve embeddings; no user-facing cost dashboard
(token usage is in Grafana only); the Node automation service remains local-only.

## Adding another provider

1. Add the value to `ProviderType.java` and write a migration that widens
   `chk_user_ai_providers_type` (never edit an applied migration).
2. If it speaks the OpenAI chat-completions protocol, add it to `OpenAiCompatibleAdapter`'s type set
   (and its JSON-mode set if it supports `response_format`); otherwise write a `CloudAiAdapter`.
3. Add its default endpoint to `ProviderEndpoints`, and its model ladder and a place in each
   task's provider order to `ModelCatalog`.
4. Add it to `PROVIDER_TYPES` in `frontend/src/api/aiProviders.ts`.
5. `everyProviderTypeHasAnAdapterAndNoneServesEmbeddings` and
   `everyUnpinnedTaskHasARuleAndEveryProviderCanServeIt` fail until steps 2–3 are done.
