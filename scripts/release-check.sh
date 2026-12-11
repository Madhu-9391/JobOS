#!/usr/bin/env bash
# Run on an isolated disposable checkout, never against a production database.
set -euo pipefail
cd "$(dirname "$0")/.."
for cmd in docker npm python3 xvfb-run; do command -v "$cmd" >/dev/null || { echo "Missing $cmd" >&2; exit 1; }; done
[[ ! -e .env ]] || { echo 'Use a fresh checkout without .env for the disposable integration run' >&2; exit 1; }
# Base Compose uses fixed names and localhost ports. Never reuse an existing stack.
if docker ps -a --format '{{.Names}}' | grep -q '^jobos-'; then echo 'Existing JobOS containers detected; use a disposable host' >&2; exit 1; fi
rm -f verification/release-evidence.json
source_digest=$(python3 scripts/release-evidence.py fingerprint)
cp .env.example .env
trap 'docker compose down -v --remove-orphans; rm -f .env' EXIT
bash scripts/generate-secrets.sh .env
python3 scripts/check-compose-source.py
python3 -m unittest discover -s scripts/tests -v
python3 scripts/audit-static.py
python3 scripts/check-contract.py
(cd frontend && npm ci && npm run build && npm run lint)
(cd automation && npm ci && npm run test:unit && npx playwright install --with-deps chromium chrome)
docker compose config --quiet
DOMAIN=jobos.example.com SMTP_HOST=smtp.example.com SMTP_PORT=587 SMTP_USERNAME=ci SMTP_PASSWORD=ci-placeholder JOBOS_EMAIL_FROM=ci@example.com docker compose -f docker-compose.yml -f docker-compose.prod.yml config --quiet
docker compose up -d --build --wait --wait-timeout 1800
(cd automation && npm run test:e2e && node tests/profile-upload.e2e.mjs && node tests/submission-receipt.e2e.mjs && JOBOS_DESKTOP_BROWSER=chrome xvfb-run -a node tests/desktop-session.e2e.mjs && node tests/ats-catalog.e2e.mjs && node tests/beast-preparation.e2e.mjs && node tests/navigation-guard.e2e.mjs && node tests/document-upload.e2e.mjs)
python3 scripts/release-evidence.py record --expected "$source_digest"
echo 'PASS: build, unit tests, Compose startup and existing database-backed browser integration suite. Real provider and portal tests still required.'
