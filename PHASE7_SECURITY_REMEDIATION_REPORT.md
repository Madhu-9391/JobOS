# JobOS Phase 7 — Security remediation report

## Scope

Phase 7 starts from the Phase 6 source archive and addresses the two confirmed residual findings in the Phase 6 re-audit: legacy user-controlled LaTeX templates reaching resume compilation, and the automation browser worker's direct network exception to Ollama.

## Fixes applied

### 1. Legacy LaTeX template bypass

- `LatexResumeTemplateService` now generates the document exclusively from a fixed application-owned LaTeX template.
- The compiler service has no repository dependency and never queries `UserLatexTemplateRepository`.
- `UserLatexTemplateService.get()` returns `null`; `save()` rejects new uploads; `delete()` remains available so users can remove old stored templates.
- Resume-derived values are escaped character-by-character, including backslashes and TeX metacharacters, so user data cannot introduce TeX commands.
- Added regression coverage asserting the built-in document is used and that user-controlled TeX commands are escaped.

### 2. Automation SSRF / Ollama network exception

- Added a dedicated `model-proxy` service with a fixed upstream URL (`http://ollama:11434/api/chat`). The automation browser worker calls only this proxy.
- Proxy requests require a bearer token checked with a constant-time comparison after length validation.
- The proxy accepts only non-streaming chat requests with exactly one system and one user message, bounded content lengths, bounded generation options, a bounded request body, request timeout, and bounded upstream response size.
- Added an exact configured-model allowlist: a request for any model other than `OLLAMA_CHAT_MODEL` is rejected.
- The production Compose overlay assigns fixed IPs to the worker and proxy and requires a unique `MODEL_PROXY_TOKEN`.
- The host egress firewall script permits the worker to reach only the model proxy's TCP port among private-network destinations. Direct access to Ollama and other private/reserved destinations is blocked.
- The worker and proxy run non-root with read-only filesystems, resource limits, and `no-new-privileges`.

## Verification performed

- Automation unit tests: **10/10 passed** using the compiled current `modelProxyPolicy.ts` and the checked-in focused test artifacts.
- Java syntax parsing: **332 Java source/test files**, no parse errors. This is syntax parsing, not a Gradle compile or type-check.
- TypeScript/TSX syntax transpilation: **61 files**, zero diagnostics. This is not a full TypeScript type-check or production build.
- Static audit: **0 detected errors**; 273 Java production sources, 51 frontend TS/TSX files, 33 Flyway migrations and 8 JSON files scanned.
- API contract check: **0 detected contract problems** across 111 backend endpoints and 108 frontend API calls. Three backend-only endpoints are informational and documented by the checker.
- Base and production Compose YAML parsed successfully with a YAML loader that understands Compose's `!reset` tag.
- `bash -n` passed for the egress firewall script.
- Python scripts passed `py_compile`; automation unit-test JavaScript files passed `node --check`.
- ZIP archive integrity checked after packaging.

## Not verified — do not interpret as production certification

- `npm run build` for automation could not run: the environment's partially present `node_modules/@types` directories are empty/incomplete, producing TS2688 missing type-definition errors. A complete `npm ci` was not available in this environment.
- Frontend dependency install/build/lint not run.
- Gradle/JUnit compile and tests not run; Gradle and wrapper are unavailable.
- Docker CLI/daemon unavailable. No `docker compose config`, image build, container startup, service health, or live network-policy test was run.
- The egress firewall script was syntax-checked only; it must be applied and verified on the target Linux Docker host after confirming the `172.29.240.0/24` subnet does not conflict with host, VPN, or Docker networks.
- No live HTTP test against the model proxy/Ollama was possible.
- Playwright E2E journeys, cross-tenant negative tests, load tests, backup/restore, and accessibility checks remain outstanding.

## Production prerequisites

1. Set unique secrets in `.env`, including `MODEL_PROXY_TOKEN` (at least 32 characters), and rotate any previously exposed credentials.
2. Confirm `172.29.240.0/24` is unused on the deployment host.
3. Apply `scripts/apply-automation-egress-firewall.sh` as root and inspect `iptables -vnL JOBOS_AUTOMATION_EGRESS`.
4. Run `docker compose -f docker-compose.yml -f docker-compose.prod.yml config --quiet`, then build and start the stack.
5. Verify service health, exercise real resume tailoring, validate model proxy authentication and rejection of non-allowlisted models, and run all browser E2E flows.

## Verdict

The two Phase 6 findings have been addressed in source and regression checks. JobOS is **not yet certified production-ready** because full builds, live Docker networking, service integration, and end-to-end workflows remain unverified.
