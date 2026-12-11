# JobOS uploaded-source audit and remediation report

**Audit date:** 2026-11-22  
**Source of truth:** the user's uploaded `jobos.zip`, extracted to a clean working copy. The original upload was not modified.  
**Scope:** source-level architecture and configuration review, security review of compilation and model-proxy paths, static consistency checks, focused regression checks, and packaging.

## Executive result

The uploaded archive was valid, but this fresh audit found three concrete defects. All three were corrected in the returned source archive:

1. The backend Docker image build did not execute the test suite even though the repository's static audit required it.
2. The automation container used a Playwright 1.46.0 browser image while its lockfile installed Playwright 1.64.1. Playwright requires the browser image and project package versions to match.
3. Cover-letter LaTeX generation escaped ordinary TeX metacharacters but did not escape backslashes. AI-generated or externally sourced content could therefore introduce TeX commands into the document compiled by the API process.

The source-level fixes and available focused checks passed. **This archive is not certified bug-free or production-ready** because the environment had no Docker CLI/daemon or Gradle installation, and npm registry access failed with DNS `EAI_AGAIN`. Complete builds, live service checks, JUnit, database migration tests, and browser E2E could not be rerun against this exact source snapshot.

## Defects found and fixes applied

### F-01 — Backend image build skipped tests

**Severity:** High (release-process defect)  
**Evidence:** `backend/core-api/Dockerfile` invoked `gradle clean bootJar --no-daemon`; tests were therefore not a build gate. The repository's own `scripts/audit-static.py` failed with one error on the uploaded source.

**Fix:**
- Changed the image build step to `gradle clean test bootJar --no-daemon`.
- Made the Gradle `BootJar` task depend on `test`, so a runnable JAR cannot be built through that task without the test task completing successfully.
- Extended `scripts/audit-static.py` to guard both requirements against future regression.

**Verification:** The updated static audit passes with zero errors. A real Gradle build/JUnit run remains blocked because neither a Gradle executable nor a Gradle wrapper is present and Docker is unavailable.

### F-02 — Playwright browser image/package version mismatch

**Severity:** High (automation container may fail to launch browsers)  
**Evidence:** `automation/package-lock.json` resolved `playwright` and `playwright-core` to `1.64.1`, while `automation/Dockerfile` used `mcr.microsoft.com/playwright:v1.46.0-jammy`.

**Fix:**
- Pinned `automation/package.json` to exact `playwright: 1.64.1`.
- Updated the package-lock root declaration to the same exact version (the locked package itself was already 1.64.1).
- Updated the automation image to `mcr.microsoft.com/playwright:v1.64.1-jammy`.
- Extended `scripts/audit-static.py` to compare package.json, package-lock and Docker image versions.

**Verification:** The package declaration, lockfile root, resolved package and Docker image now all agree on 1.64.1. The static audit validates this. Docker image pull/build and browser launch were not run here.

### F-03 — Cover-letter LaTeX command injection via backslash

**Severity:** High (untrusted generated/external text reached a document compiler)  
**Evidence:** `CoverLetterTemplateService` escaped `& % $ # _ { }` but not `\\`. The cover-letter worker inserted AI-produced content, job title, company and user name into LaTeX, then sent the source to `ResumeCompilationService`.

**Fix:**
- Added `com.jobos.common.latex.LatexEscaper`, which escapes backslash command introducers and all common TeX metacharacters character-by-character.
- Replaced the cover-letter service's partial regex escaping with the shared escaper for every external text field.
- Routed resume text escaping through the same utility.
- Preserved application-owned LaTeX skill bullet markup by escaping individual skill values and joining them with the built-in TeX separator.
- Added `CoverLetterTemplateServiceTest` regression tests and expanded `LatexResumeTemplateServiceTest` for command injection and formatting.

**Verification:** The actual changed Java service classes compiled in a focused `javac` harness (using a minimal annotation stub for Spring's `@Component`). Runtime assertions passed for injected `\\input`, `\\write18`, `\\include`, `\\catcode`, TeX metacharacters, and preservation of the built-in skills separator. The full JUnit suite was not run.

## Other reviewed paths and known functional limitation

- Resume LaTeX generation uses an application-owned document template and shared text escaping.
- Cover-letter generation now uses the same escaping rules.
- The user-uploaded/custom LaTeX template feature remains deliberately disabled in this source: `UserLatexTemplateService.save()` rejects new custom templates and `get()` returns `null`; deletion of old stored templates remains available. This avoids feeding arbitrary user TeX into the in-process compiler, but it is still a functional limitation. A separately isolated, no-network/no-secrets compilation worker is required before safely restoring that feature. If custom templates are part of the required product scope, this is a release blocker.
- The model proxy has a fixed Ollama upstream, a bearer-token check, an exact configured model allowlist, request-size/content limits, bounded generation options, a timeout, and a bounded upstream response. The production egress firewall script is included but was not applied or tested on a live Linux Docker host in this environment.
- The uploaded archive contains a previous `runtime-validation-report.md` dated 2026-11-18. It records 300 backend tests and three browser workflows passing at that time. Those are historical results and were not independently reproduced against this exact uploaded snapshot.

## Verification performed in this audit

| Check | Result | Detail |
|---|---|---|
| Uploaded ZIP integrity | PASS | Original ZIP passed `unzip -t` before extraction |
| Updated static audit | PASS | 274 production Java files, 51 frontend TS/TSX files, 33 migrations, 8 JSON files; 0 errors |
| API contract scan | PASS | 111 backend endpoints, 108 frontend API calls, 0 detected contract problems |
| Unmatched endpoint notes | INFO | `/api/auth/refresh` is called by the raw Axios client; tracking pixel is an external email endpoint; CareerOS plans endpoint was not detected in frontend calls |
| Java syntax parse | PASS | 334 Java source/test files parsed; parse errors: 0. This is not compilation/type-checking |
| TypeScript/TSX syntax transpilation | PASS | 61 implementation files; 0 syntax diagnostics. This is not full type-checking |
| Automation focused unit tests | PASS | 10/10 passed after transpiling the focused TypeScript source modules; this is not the full automation build |
| LaTeX regression harness | PASS | Focused `javac` compilation and runtime security/format assertions passed |
| Compose/YAML parse | PASS | 9 YAML files parsed, including Compose `!reset` |
| JSON parse | PASS | 8 JSON files parsed |
| Shell/Python/test-JS syntax | PASS | `bash -n`, Python `py_compile`, and `node --check` on automation test scripts passed |
| Secret-file scan | PASS | No `.env`, `.pem`, or `.key` files found in the extracted source |
| Frontend full build/type-check | BLOCKED | Dependencies unavailable; missing React/Axios modules caused TypeScript resolution errors |
| Automation full TypeScript build | BLOCKED | `npm ci` timed out; npm log showed registry DNS `EAI_AGAIN` and incomplete type packages |
| Backend Gradle/JUnit suite | BLOCKED | No Gradle executable or wrapper available |
| Docker Compose config/build/start | BLOCKED | Docker CLI/daemon unavailable |
| PostgreSQL/Flyway/Redis/RabbitMQ/MinIO/Ollama runtime | NOT RUN | Requires live services |
| Five browser E2E flows | NOT RUN | Playwright runtime stack could not be started here |
| Production firewall validation | NOT RUN | Requires target Linux Docker host/root access and subnet conflict check |
| Full cross-tenant, load, accessibility, backup/restore tests | NOT RUN | Requires full runtime test environment and test accounts/data |

## Release verdict

**NOT PRODUCTION-CERTIFIED.** The three defects found in this source snapshot have been fixed and the available checks pass. There are still meaningful gaps: full dependency-backed builds and live E2E were not run, custom LaTeX template management is disabled, and production network policy has not been applied/tested on the target host.

Do not treat syntax parsing or focused unit checks as proof that the complete system works. Before release, run the backend test/image build, both npm clean installs and builds, Docker Compose configuration and startup, fresh/upgraded database migrations, service health checks, all five browser E2E journeys, cross-user negative tests for every user-owned module, and the production egress firewall verification.
