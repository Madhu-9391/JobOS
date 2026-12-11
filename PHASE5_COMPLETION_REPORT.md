# JobOS Phase 5 — Release-gate hardening

## Scope

Phase 5 does not add speculative product features. It hardens clean-checkout validation and adds repeatable CI so the full project can be built on a runner with the required toolchains.

## Changes

1. Fixed `automation/package.json` so `npm run test:unit` runs the TypeScript build before executing tests that import `dist/*.js`. A clean checkout no longer relies on a developer having manually generated `dist` first.
2. Added `.github/workflows/ci.yml` with independent jobs for:
   - Java 21 backend `clean test bootJar` using Gradle.
   - Frontend `npm ci`, production build and lint.
   - Browser automation `npm ci`, TypeScript build and unit tests.
   - Docker Compose model validation using `.env.example`.

## Validation performed in this environment

- `scripts/audit-static.py`: passed; 272 Java sources, 51 frontend TS/TSX files, 33 Flyway migrations; zero reported errors.
- `scripts/check-contract.py`: passed; 111 backend endpoints, 108 frontend API calls; zero detected contract problems. Three backend endpoints are intentionally not referenced by the frontend: career plan listing, tracking pixel, and token refresh.
- Automation focused unit tests: 7/7 passed after transpiling the two tested source modules with the globally installed TypeScript transpiler. This validates the test logic and runtime behavior of those modules, but is **not** a substitute for the full package TypeScript build.
- JavaScript test files: `node --check` passed.
- Shell scripts: `bash -n` passed.
- JSON files: parsed successfully.

## Blocked / not verified

- `npm ci` for automation timed out. The extracted `node_modules` tree is incomplete, so `npm run build` fails due missing `@types` packages. Full automation package build is not certified.
- Frontend dependency installation and build were not completed.
- Gradle is not installed in this environment and the repository does not include a Gradle wrapper; backend compilation, JUnit tests and boot JAR are not verified.
- Docker CLI/daemon is unavailable; Compose validation, image builds, service startup, health checks, migrations and persistent-volume behavior are not verified.
- No live PostgreSQL/RabbitMQ/Redis/MinIO/SMTP/Ollama/Apify integration or browser E2E tests were run.
- GitHub Actions workflow has been authored but has not run on GitHub. Its green status is still required before release certification.

## Release decision

**Not 100% complete and not production-certified.** Phase 5 improves repeatability and fixes a test-command defect, but external execution is required to close the environment-blocked gates. Do not describe the project as production-ready until all CI jobs pass and the Docker/E2E/live-integration checklist is completed against a disposable test environment.
