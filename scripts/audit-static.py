#!/usr/bin/env python3
"""Dependency-free static consistency checks for the JobOS source tree."""
from __future__ import annotations

import json
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
ERRORS: list[str] = []
WARNINGS: list[str] = []


def error(message: str) -> None:
    ERRORS.append(message)


def check_package_lock(folder: str) -> None:
    package_path = ROOT / folder / "package.json"
    lock_path = ROOT / folder / "package-lock.json"
    if not package_path.exists() or not lock_path.exists():
        error(f"{folder}: package.json or package-lock.json is missing")
        return
    package = json.loads(package_path.read_text(encoding="utf-8"))
    lock = json.loads(lock_path.read_text(encoding="utf-8"))
    locked_root = lock.get("packages", {}).get("", {})
    declared = {**package.get("dependencies", {}), **package.get("devDependencies", {})}
    resolved = {**locked_root.get("dependencies", {}), **locked_root.get("devDependencies", {})}
    if package.get("name") != lock.get("name"):
        error(f"{folder}: package name differs from lockfile")
    if declared != resolved:
        error(f"{folder}: package.json direct dependencies differ from lockfile root")


def main() -> int:
    migrations = list((ROOT / "backend/core-api/src/main/resources/db/migration").glob("V*__*.sql"))
    versions: list[int] = []
    for migration in migrations:
        match = re.match(r"V(\d+)__.+\.sql$", migration.name)
        if not match:
            error(f"Migration filename is invalid: {migration.name}")
            continue
        versions.append(int(match.group(1)))
    if len(versions) != len(set(versions)):
        error("Flyway migration versions are duplicated")
    numeric_versions = sorted(versions)
    if numeric_versions and numeric_versions != list(range(1, max(numeric_versions) + 1)):
        error(f"Flyway migration sequence has gaps: {numeric_versions}")

    java_root = ROOT / "backend/core-api/src/main/java"
    java_count = 0
    for java_file in java_root.rglob("*.java"):
        java_count += 1
        source = java_file.read_text(encoding="utf-8", errors="replace")
        if "@Lock" in source and "nativeQuery = true" in source:
            error(f"Potential JPA @Lock/native-query conflict: {java_file.relative_to(ROOT)}")

    ts_root = ROOT / "frontend/src"
    ts_count = 0
    tsconfig = json.loads((ROOT / "frontend/tsconfig.json").read_text(encoding="utf-8"))
    target = str(tsconfig.get("compilerOptions", {}).get("target", "ES3")).upper()
    for ts_file in list(ts_root.rglob("*.ts")) + list(ts_root.rglob("*.tsx")):
        if ts_file.name.endswith(".d.ts"):
            continue
        ts_count += 1
        source = ts_file.read_text(encoding="utf-8", errors="replace")
        if "replaceAll(" in source and target in {"ES3", "ES5", "ES6", "ES2015", "ES2016", "ES2017", "ES2018", "ES2019", "ES2020"}:
            error(f"String.replaceAll requires ES2021+: {ts_file.relative_to(ROOT)}")

    for folder in ("frontend", "automation"):
        check_package_lock(folder)

    # Keep API error handling consistent across backend, frontend and container builds.
    error_handler = ROOT / "backend/core-api/src/main/java/com/jobos/common/exception/GlobalExceptionHandler.java"
    error_dto = ROOT / "backend/core-api/src/main/java/com/jobos/common/dto/ErrorResponse.java"
    frontend_errors = ROOT / "frontend/src/api/errors.ts"
    auth_hook = ROOT / "frontend/src/hooks/useAuth.ts"
    security_config = ROOT / "backend/core-api/src/main/java/com/jobos/common/config/SecurityConfig.java"
    api_handler = error_handler.read_text(encoding="utf-8")
    dto_source = error_dto.read_text(encoding="utf-8")
    frontend_error_source = frontend_errors.read_text(encoding="utf-8")
    auth_hook_source = auth_hook.read_text(encoding="utf-8")
    security_source = security_config.read_text(encoding="utf-8")
    for required in ("DATABASE_UNAVAILABLE", "SESSION_SERVICE_UNAVAILABLE",
                     "EMAIL_SERVICE_UNAVAILABLE", "correlationId", "DataIntegrityViolationException"):
        if required not in api_handler:
            error(f"API error handler is missing expected classification: {required}")
    if "correlationId" not in dto_source:
        error("ErrorResponse must expose a correlationId for support diagnostics")
    if "authenticationEntryPoint" not in security_source or "accessDeniedHandler" not in security_source:
        error("Spring Security 401/403 responses must use the shared API error response contract")
    if "fieldErrors" not in frontend_error_source or "apiErrorMessage" not in auth_hook_source:
        error("Frontend authentication errors must use the shared API error contract")
    dockerfile = (ROOT / "backend/core-api/Dockerfile").read_text(encoding="utf-8")
    if "-x test" in dockerfile or not re.search(r"\bgradle(?:\s+clean)?\s+test\s+bootJar\b", dockerfile):
        error("Backend container build must execute the unit test suite before packaging")
    gradle_build = (ROOT / "backend/core-api/build.gradle.kts").read_text(encoding="utf-8")
    if not re.search(r'dependsOn\(tasks\.named\("test"\)\)', gradle_build):
        error("BootJar must depend on the backend test task so no runnable artifact bypasses tests")
    # Playwright's browser binaries are version-coupled to the npm package.
    automation_package = json.loads((ROOT / "automation/package.json").read_text(encoding="utf-8"))
    automation_lock = json.loads((ROOT / "automation/package-lock.json").read_text(encoding="utf-8"))
    declared_playwright = automation_package.get("dependencies", {}).get("playwright", "")
    locked_playwright = automation_lock.get("packages", {}).get("node_modules/playwright", {}).get("version", "")
    automation_dockerfile = (ROOT / "automation/Dockerfile").read_text(encoding="utf-8")
    image_match = re.search(r"^FROM mcr\.microsoft\.com/playwright:v([0-9]+\.[0-9]+\.[0-9]+)(?:-[a-z]+)?", automation_dockerfile, re.MULTILINE)
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", declared_playwright):
        error("Automation Playwright dependency must be pinned to an exact version")
    if not locked_playwright or locked_playwright != declared_playwright:
        error("Automation Playwright dependency does not match the locked package version")
    if not image_match or image_match.group(1) != locked_playwright:
        error("Automation Playwright Docker image version must match the locked Playwright package")

    # JSON files are parsed to catch malformed package, dashboard, or tool configuration.
    json_count = 0
    for json_file in ROOT.rglob("*.json"):
        if any(part in {"node_modules", "build", "dist", ".git", ".gradle", "verification"} for part in json_file.parts):
            continue
        json.loads(json_file.read_text(encoding="utf-8-sig"))
        json_count += 1

    contract = subprocess.run(
        [sys.executable, str(ROOT / "scripts/check-contract.py")],
        cwd=ROOT, text=True, capture_output=True, check=False,
    )
    if contract.returncode != 0 or "PROBLEMS (0)" not in contract.stdout:
        error("API contract checker failed; see scripts/check-contract.py output")
    else:
        print(contract.stdout.rstrip())

    print(f"Java source files scanned: {java_count}")
    print(f"Frontend TypeScript files scanned: {ts_count}")
    print(f"Flyway migrations: {len(migrations)}")
    print(f"JSON files parsed: {json_count}")
    print(f"Errors: {len(ERRORS)}")
    for issue in ERRORS:
        print(f"ERROR: {issue}")
    for warning in WARNINGS:
        print(f"WARNING: {warning}")
    return 1 if ERRORS else 0


if __name__ == "__main__":
    raise SystemExit(main())
