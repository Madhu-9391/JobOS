#!/usr/bin/env bash
#
# First-run check of the AI providers feature against a RUNNING stack.
#
#     make up                              # or however you start JobOS
#     ./scripts/smoke-ai-providers.sh
#
# Unit tests can't show that the pieces work TOGETHER in the real application. This does: Spring
# routing and JSON binding, the security filters, the Flyway migrations (V14/V15), Hibernate's
# mapping of the new tables, the encryption key, and the audit-log JSON column.
#
# It registers two throw-away users (jobos-smoke-...@example.com), adds a FAKE API key, and removes
# the provider again. The "test connection" step sends that fake key to the real provider (which
# rejects it) - set SKIP_NETWORK=1 to skip that step. Needs only bash and curl.
#
# Environment:  BASE_URL      default http://localhost:8080
#               SKIP_NETWORK  1 = do not contact the real provider
#
# Exit status:  0 every check passed, 1 something failed, 2 the stack is not reachable.

set -u

BASE_URL="${BASE_URL:-http://localhost:8080}"
BASE_URL="${BASE_URL%/}"
SKIP_NETWORK="${SKIP_NETWORK:-0}"
TMP="$(mktemp)"
trap 'rm -f "$TMP"' EXIT

STAMP="$(date +%s)-$$"
EMAIL_A="jobos-smoke-a-$STAMP@example.com"
EMAIL_B="jobos-smoke-b-$STAMP@example.com"
PASSWORD="SmokeTest-12345"
FAKE_KEY="sk-smoke-test-0000000000abcd"

passed=0
failed=0
TOKEN=""
STATUS=""
BODY=""

say()     { printf '\n== %s\n' "$1"; }
ok()      { printf '  PASS  %s\n' "$1"; passed=$((passed + 1)); }
bad()     { printf '  FAIL  %s\n          %s\n' "$1" "$2"; failed=$((failed + 1)); }
snippet() { printf '%s' "$BODY" | tr '\n' ' ' | head -c 240; }

# call METHOD PATH [JSON]  ->  sets STATUS and BODY
call() {
  local method="$1" path="$2" data="${3-}"
  local args=(-s -o "$TMP" -w '%{http_code}' -X "$method" "$BASE_URL$path" -H 'Content-Type: application/json')
  [ -n "$TOKEN" ] && args+=(-H "Authorization: Bearer $TOKEN")
  [ -n "$data" ] && args+=(--data "$data")
  STATUS="$(curl "${args[@]}" 2>/dev/null)" || STATUS="000"
  BODY="$(cat "$TMP")"
}

# expect "description" CODE [CODE...]  - the last response must have one of these statuses
expect() {
  local description="$1" code
  shift
  for code in "$@"; do
    if [ "$STATUS" = "$code" ]; then ok "$description"; return; fi
  done
  bad "$description" "expected HTTP $*, got $STATUS: $(snippet)"
}
has()   { case "$BODY" in *"$1"*) ok "$2" ;; *) bad "$2" "response lacks $1: $(snippet)" ;; esac; }
hasnt() { case "$BODY" in *"$1"*) bad "$2" "response unexpectedly contains $1: $(snippet)" ;; *) ok "$2" ;; esac; }
field() { printf '%s' "$BODY" | sed -n "s/.*\"$1\":\"\([^\"]*\)\".*/\1/p" | head -n1; }

register() {  # register EMAIL -> sets TOKEN from the response
  TOKEN=""
  call POST /api/auth/register "{\"email\":\"$1\",\"password\":\"$PASSWORD\",\"fullName\":\"AI Smoke Test\"}"
  if [ "$STATUS" = "200" ] || [ "$STATUS" = "201" ]; then
    TOKEN="$(field accessToken)"
    if [ -n "$TOKEN" ]; then ok "registered $1"; return; fi
  fi
  bad "register $1" "HTTP $STATUS: $(snippet)"
}

# ---------------------------------------------------------------------------------------------
say "Is the stack up?  ($BASE_URL)"
code="$(curl -s -o /dev/null -w '%{http_code}' "$BASE_URL/actuator/health" 2>/dev/null)" || code="000"
if [ "$code" != "200" ]; then
  printf '  Nothing healthy answered at %s (HTTP %s).\n  Start the stack (make up), or point BASE_URL at it.\n' "$BASE_URL" "$code"
  exit 2
fi
ok "the API answers its health check"

say "Authentication is required"
call GET /api/ai/providers
expect "an unauthenticated request is refused" 401 403

say "A new user starts with nothing"
register "$EMAIL_A"
call GET /api/ai/providers
expect "listing providers works" 200
has '[]' "a new user has no providers"
call GET /api/ai/settings
expect "reading the cloud switch works" 200
has '"cloudEnabled":false' "cloud use starts switched off"
call GET /api/ai/routing
expect "reading per-task preferences works" 200
has 'COVER_LETTER' "tasks that can be routed are listed"
hasnt 'EMBEDDING' "embeddings are not routable (they always run locally)"

say "Bad requests are refused cleanly - never a 500"
call POST /api/ai/providers "{\"providerType\":\"OPENAI\",\"apiKey\":\"$FAKE_KEY\",\"cloudConsent\":false}"
expect "adding a provider without consent is refused" 400
has 'CLOUD_CONSENT_REQUIRED' "...with the consent error code"
call POST /api/ai/providers '{"providerType":"OPENAI","apiKey":"short","cloudConsent":true}'
expect "a too-short key is refused" 400
call POST /api/ai/providers "{\"providerType\":\"NOPE\",\"apiKey\":\"$FAKE_KEY\",\"cloudConsent\":true}"
expect "an unknown provider type is a 400, not a 500" 400
hasnt "$FAKE_KEY" "...and the error does not echo the submitted key"
call POST /api/ai/providers '{ this is not json'
expect "malformed JSON is a 400, not a 500" 400
call DELETE /api/ai/providers/not-a-uuid
expect "a non-UUID id is a 400, not a 500" 400
call DELETE /api/ai/settings
expect "a wrong HTTP method is a 405, not a 500" 405

say "Adding a provider"
call POST /api/ai/providers "{\"providerType\":\"OPENAI\",\"apiKey\":\"$FAKE_KEY\",\"cloudConsent\":true}"
expect "adding a provider works (this exercises encryption and the new tables)" 201
has '"keyLast4":"abcd"' "only the last four characters of the key come back"
hasnt "$FAKE_KEY" "the full key is never returned"
call POST /api/ai/providers "{\"providerType\":\"OPENAI\",\"apiKey\":\"$FAKE_KEY\",\"cloudConsent\":true}"
expect "adding the same provider twice is refused" 409
has 'PROVIDER_ALREADY_EXISTS' "...with its error code"
call GET /api/ai/providers
expect "listing providers works again" 200
has '"providerType":"OPENAI"' "the provider is listed"
hasnt "$FAKE_KEY" "the list never contains the key"
hasnt 'encryptedApiKey' "...nor the stored ciphertext"
PROVIDER_ID="$(field id)"
if [ -n "$PROVIDER_ID" ]; then ok "the provider has an id"; else bad "the provider has an id" "$(snippet)"; fi
call GET /api/ai/settings
has '"cloudEnabled":true' "adding the first provider switched cloud use on"

say "Testing the connection"
if [ "$SKIP_NETWORK" = "1" ]; then
  printf '  (skipped: SKIP_NETWORK=1)\n'
else
  call POST "/api/ai/providers/$PROVIDER_ID/test"
  expect "the test endpoint answers 200 (a fake key is reported as a failed test, not as an error)" 200
  has '"status":"' "...with a status"
  hasnt "$FAKE_KEY" "...and the message never contains the key"
  call GET /api/ai/providers
  has '"lastTestStatus":"FAILED"' "the failed result was remembered"
fi

say "Changing a provider"
call PATCH "/api/ai/providers/$PROVIDER_ID" '{"enabled":false}'
expect "disabling a provider works" 200
has '"enabled":false' "...and sticks"
call PATCH "/api/ai/providers/$PROVIDER_ID" '{"defaultModel":"bad model"}'
expect "a model id with a space is refused" 400
has 'INVALID_MODEL' "...with its error code"
call PATCH "/api/ai/providers/$PROVIDER_ID" '{"defaultModel":"my-model","enabled":true}'
expect "setting a model override and re-enabling works" 200
has 'my-model' "...and the override is stored"

say "Preferred provider per task"
call PUT /api/ai/routing "{\"task\":\"COVER_LETTER\",\"providerId\":\"$PROVIDER_ID\"}"
expect "pinning a provider to a task works" 200
has '"providerType":"OPENAI"' "...and is reported"
call PUT /api/ai/routing "{\"task\":\"EMBEDDING\",\"providerId\":\"$PROVIDER_ID\"}"
expect "pinning the embedding task is refused" 400
has 'TASK_NOT_ROUTABLE' "...with its error code"
call PUT /api/ai/routing '{"task":"COVER_LETTER","providerId":null}'
expect "clearing the pin works" 200
has '"providerId":null' "...and is reported"

say "The privacy switch"
call PUT /api/ai/settings/cloud '{"enabled":false}'
expect "switching cloud use off works" 200
has '"cloudEnabled":false' "...and is reported"
call GET /api/ai/settings
has '"cloudEnabled":false' "...and persists"

say "Users cannot see or touch each other's providers"
TOKEN_A="$TOKEN"
register "$EMAIL_B"
call GET /api/ai/providers
has '[]' "a second user does not see the first user's provider"
call DELETE "/api/ai/providers/$PROVIDER_ID"
expect "deleting someone else's provider looks like it doesn't exist" 404
has 'PROVIDER_NOT_FOUND' "...with the not-found error code"
call PATCH "/api/ai/providers/$PROVIDER_ID" '{"enabled":false}'
expect "changing someone else's provider is refused" 404
call POST "/api/ai/providers/$PROVIDER_ID/test"
expect "testing someone else's provider is refused" 404
call PUT /api/ai/routing "{\"task\":\"COVER_LETTER\",\"providerId\":\"$PROVIDER_ID\"}"
expect "pinning someone else's provider is refused" 404
TOKEN="$TOKEN_A"

say "Removing a provider"
call DELETE "/api/ai/providers/$PROVIDER_ID"
expect "removing your own provider works" 204
call GET /api/ai/providers
has '[]' "...and it is gone"

# ---------------------------------------------------------------------------------------------
printf '\n%s passed, %s failed\n' "$passed" "$failed"
printf 'Two throw-away accounts were created: %s and %s (password %s).\n' "$EMAIL_A" "$EMAIL_B" "$PASSWORD"
printf 'To confirm audit entries were written:\n  SELECT action, metadata FROM audit_logs WHERE action LIKE '"'"'AI_%%'"'"' ORDER BY created_at DESC LIMIT 12;\n'
[ "$failed" -eq 0 ]
