"""Dependency-aware sequential acceptance runner for isolated JobOS stacks."""
from __future__ import annotations

import argparse
import base64
import csv
import datetime
import html
import json
import os
import pathlib
import re
import secrets
import shutil
import socket
import subprocess
import sys
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

import yaml

ROOT = pathlib.Path(__file__).resolve().parents[1]
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(errors="replace")
STATUSES = ("PASS", "FAIL", "BLOCKED", "NOT_EXECUTED", "RUNNING")
GATES = {
    "G01 infrastructure isolation and health": ["docker-engine", "compose-config", "stack-startup", "health-stability"],
    "G02 database migrations and upgrade path": ["migrations-48", "migration-upgrade-43-48"],
    "G03 registration login authorization isolation": ["e2e.job-flow.e2e", "functional.auth-isolation"],
    "G04 job discovery filtering dedupe persistence": ["e2e.job-flow.e2e", "functional.jobs-dedupe", "e2e.ats-catalog.e2e"],
    "G05 resume extraction ATS tailoring": ["e2e.profile-upload.e2e", "functional.resume-artifacts"],
    "G06 PDF and DOCX generation": ["functional.resume-artifacts", "e2e.beast-preparation.e2e"],
    "G07 Beast Mode queue to application": ["e2e.beast-preparation.e2e", "reliability.checkpoint-recovery"],
    "G08 local browser session persistence": ["e2e.desktop-session.e2e", "e2e.resume-tailor-refresh.e2e"],
    "G09 forms documents receipts submission": ["e2e.document-upload.e2e", "e2e.navigation-guard.e2e", "e2e.submission-receipt.e2e", "functional.application-forms"],
    "G10 recruiter discovery referrals": ["functional.recruiter-referral", "controlled.recruiter-provider"],
    "G11 email sending reply tracking": ["functional.email-followups", "controlled.email-fixtures"],
    "G12 application tracking followups": ["e2e.application-flow.e2e", "e2e.saved-jobs-flow.e2e", "functional.email-followups"],
    "G13 AI provider reliability fallback": ["functional.ai-fallback", "e2e.module-flow.e2e"],
    "G14 interview prep career intelligence": ["functional.career-intelligence", "e2e.module-flow.e2e"],
    "G15 failure injection backup recovery": ["reliability.worker-restart", "reliability.rabbitmq-recovery", "reliability.database-recovery", "reliability.duplicate-events", "reliability.checkpoint-recovery", "backup-restore"],
    "G16 security load production staging": ["dependency-scan", "security.http", "load-test", "production-config", "staging-rollback", "external.live-providers", "external.real-submission"],
}


def parse_args():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--run-id", help="Reuse a deterministic run identifier")
    p.add_argument("--resume", help="Resume an existing run identifier")
    p.add_argument("--rerun-failed", action="store_true", help="Reset non-passing checks and rerun them")
    p.add_argument("--only", nargs="*", default=[], help="Run only named checks and missing dependencies")
    p.add_argument("--skip", nargs="*", default=[], help="Skip named checks")
    p.add_argument("--cleanup", action="store_true", help="Remove the isolated stack after the run")
    p.add_argument("--keep-stack", action="store_true", help="Keep the isolated stack running after the run")
    p.add_argument("--timeout-factor", type=float, default=1.0)
    return p.parse_args()


ARGS = parse_args()
RUN = ARGS.resume or ARGS.run_id or uuid.uuid4().hex[:10]
PROJECT = "jobos-acceptance-" + RUN
OUT = ROOT / "verification" / ("acceptance-" + RUN)
OUT.mkdir(parents=True, exist_ok=True)
EVIDENCE = OUT / "evidence"
EVIDENCE.mkdir(exist_ok=True)
STATE_FILE = OUT / "state.json"
ENV_FILE = OUT / "environment.json"


def utc_now():
    return datetime.datetime.now(datetime.timezone.utc).isoformat()


def free_port(preferred):
    for candidate in [preferred] + [25000 + (int.from_bytes(secrets.token_bytes(2), "big") % 30000) for _ in range(30)]:
        with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
            s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
            try:
                s.bind(("127.0.0.1", candidate))
                return candidate
            except OSError:
                continue
    raise RuntimeError("no free host port found")


def generate_env():
    env = os.environ.copy()
    for line in (ROOT / ".env.example").read_text(encoding="utf-8").splitlines():
        match = re.match(r"^([A-Z_][A-Z_0-9]*)=(.*)$", line)
        if match:
            env[match.group(1)] = match.group(2)
    random_values = {
        "POSTGRES_PASSWORD": base64.b64encode(secrets.token_bytes(36)).decode(),
        "RABBITMQ_PASSWORD": base64.b64encode(secrets.token_bytes(36)).decode(),
        "MINIO_ROOT_PASSWORD": base64.b64encode(secrets.token_bytes(36)).decode(),
        "GRAFANA_ADMIN_PASSWORD": base64.b64encode(secrets.token_bytes(36)).decode(),
        "AUTOMATION_API_TOKEN": base64.b64encode(secrets.token_bytes(36)).decode(),
        "MODEL_PROXY_TOKEN": base64.b64encode(secrets.token_bytes(36)).decode(),
        "JWT_SECRET": base64.b64encode(secrets.token_bytes(48)).decode(),
        "JOBOS_ENCRYPTION_KEY": base64.b64encode(secrets.token_bytes(32)).decode(),
    }
    env.update(random_values)
    env.update(
        POSTGRES_DB="jobos_a_" + RUN,
        POSTGRES_USER="jobos_u_" + RUN,
        OLLAMA_CHAT_MODEL="llama3.2",
        OLLAMA_EMBED_MODEL="nomic-embed-text",
        OLLAMA_REQUEST_TIMEOUT_MS="120000",
        OLLAMA_READ_TIMEOUT_MS="600000",
        JOBOS_LOCAL_AGENT_ENABLED="false",
        JOBOS_TEST_PROJECT=PROJECT,
        JOBOS_TEST_BROWSER_CHANNEL="chrome",
        JOBOS_DESKTOP_BROWSER="chrome",
        JOBOS_AUTOMATION_FIXTURE="true",
        JOBOS_EVIDENCE_DIR=str(EVIDENCE),
        JOBOS_FRONTEND_URL=f"http://localhost:{free_port(25173)}",
        JOBOS_PUBLIC_BASE_URL=f"http://localhost:{free_port(28080)}",
        JOBOS_FRONTEND_BASE_URL=f"http://localhost:{int(os.environ.get('JOBOS_FRONTEND_PORT', '25173'))}",
        CORE_API_PORT=str(free_port(28080)),
        SMTP_HOST="mailhog",
        SMTP_PORT="1025",
        SMTP_AUTH="false",
        SMTP_STARTTLS="false",
        HUNTER_API_KEY="acceptance-fixture-key",
        HUNTER_BASE_URL=f"http://host.docker.internal:{free_port(28090)}",
        AUTOMATION_BASE_URL="http://automation:3100",
        JOBOS_HOST_OLLAMA_MODELS=str(pathlib.Path.home() / ".ollama" / "models").replace("\\", "/"),
        COMPOSE_PROJECT_NAME=PROJECT,
        COMPOSE_ENV_FILES="",
        COMPOSE_DISABLE_ENV_FILE="1",
    )
    env["JOBOS_PUBLIC_BASE_URL"] = f"http://localhost:{env['CORE_API_PORT']}"
    env["JOBOS_FRONTEND_BASE_URL"] = env["JOBOS_FRONTEND_URL"]
    for key in list(env):
        if key.startswith(("COMPOSE_", "DOCKER_")) and key not in ("COMPOSE_PROJECT_NAME", "COMPOSE_DISABLE_ENV_FILE", "COMPOSE_ENV_FILES"):
            env.pop(key, None)
    for key in ("IMAP_HOST", "IMAP_USERNAME", "IMAP_PASSWORD", "SMTP_USERNAME", "SMTP_PASSWORD",
                "OAUTH_GOOGLE_CLIENT_ID", "OAUTH_GOOGLE_CLIENT_SECRET", "OAUTH_GITHUB_CLIENT_ID", "OAUTH_GITHUB_CLIENT_SECRET"):
        env[key] = ""
    env["JOBOS_SMTP_PORT"] = str(free_port(21025))
    env["JOBOS_MAILHOG_UI_PORT"] = str(free_port(28025))
    env["JOBOS_TEST_COMPOSE_FILE"] = str(ROOT / (".acceptance-" + RUN + ".yml"))
    return env


def cached_images():
    images = {}
    for service in ("core-api", "frontend", "automation", "model-proxy"):
        candidates = [f"jobos-{service}:latest"]
        for candidate in candidates:
            result = subprocess.run(["docker", "image", "inspect", candidate], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            if result.returncode == 0:
                images[service] = candidate
                break
    return images


def generate_compose(env):
    config = yaml.safe_load((ROOT / "docker-compose.yml").read_text(encoding="utf-8"))

    def _expand_compose_value(value):
        if isinstance(value, str):
            def _replace(match):
                name = match.group(1)
                default = match.group(2)
                if name in env:
                    return str(env[name])
                return default[2:] if default else ""
            return re.sub(r"\$\{([A-Z_][A-Z0-9_]*)(:-([^}]*))?\}", _replace, value)
        if isinstance(value, dict):
            return {k: _expand_compose_value(v) for k, v in value.items()}
        if isinstance(value, list):
            return [_expand_compose_value(item) for item in value]
        return value

    config = _expand_compose_value(config)
    for name in ("prometheus", "loki", "promtail", "grafana"):
        config["services"].pop(name, None)
        config["volumes"].pop(name + "-data", None)
    config["volumes"].pop("promtail-positions", None)
    for service in config["services"].values():
        service.pop("container_name", None)
    for name in ("postgres", "redis", "rabbitmq", "minio", "ollama"):
        config["services"][name]["ports"] = []
    config["services"]["mailhog"]["ports"] = [f"127.0.0.1:{env['JOBOS_SMTP_PORT']}:1025", f"127.0.0.1:{env['JOBOS_MAILHOG_UI_PORT']}:8025"]
    config["services"]["core-api"]["ports"] = [f"127.0.0.1:{env['CORE_API_PORT']}:8080"]
    config["services"]["frontend"]["ports"] = [f"127.0.0.1:{env['JOBOS_FRONTEND_URL'].rsplit(':', 1)[1]}:80"]
    cache = cached_images()
    for service in ("core-api", "frontend", "automation", "model-proxy"):
        target = config["services"][service]
        target.pop("build", None)
        target["image"] = cache.get(service, f"jobos-acceptance-{RUN}-{service}:latest")
    models = pathlib.Path(env["JOBOS_HOST_OLLAMA_MODELS"])
    if models.is_dir():
        config["services"]["ollama-seed"] = {
            "image": "alpine:3.20",
            "restart": "no",
            "entrypoint": ["/bin/sh", "-ec"],
            "command": ["cp -a /host-models/manifests/. /models/manifests/ 2>/dev/null || true\nfor digest in $(grep -rho 'sha256:[a-f0-9]\\{64\\}' /host-models/manifests | sort -u); do\n  if [ -f \"/host-models/blobs/$digest\" ]; then cp \"/host-models/blobs/$digest\" \"/models/blobs/$digest\"; fi\ndone\nls -la /models/manifests"],
            "volumes": [{"type": "bind", "source": env["JOBOS_HOST_OLLAMA_MODELS"], "target": "/host-models", "read_only": True}, "ollama-data:/models"],
            "networks": ["jobos-net"],
        }
        config["services"]["ollama"]["depends_on"] = {"ollama-seed": {"condition": "service_completed_successfully"}}
    (ROOT / env["JOBOS_TEST_COMPOSE_FILE"]).write_text(yaml.safe_dump(config, sort_keys=False), encoding="utf-8")
    return cache


class State:
    def __init__(self):
        self.rows = {}
        self.env = {}
        self.meta = {}
        if STATE_FILE.exists():
            saved = json.loads(STATE_FILE.read_text(encoding="utf-8"))
            self.rows = saved.get("rows", {})
            self.meta = saved.get("meta", {})
        if ENV_FILE.exists():
            self.env = json.loads(ENV_FILE.read_text(encoding="utf-8"))

    def save(self):
        STATE_FILE.write_text(json.dumps({"run": RUN, "updated_utc": utc_now(), "rows": self.rows, "meta": self.meta}, indent=2), encoding="utf-8")

    def save_env(self):
        ENV_FILE.write_text(json.dumps(self.env, indent=2), encoding="utf-8")

    def record(self, name, status, detail="", seconds=0, log="", gate=""):
        self.rows[name] = {"check": name, "status": status, "detail": detail, "seconds": round(seconds, 1), "log": log, "gate": gate, "updated_utc": utc_now()}
        self.save()
        self.report()
        print(f"{status:13} {name}: {detail}", flush=True)

    def report(self):
        rows = list(self.rows.values())
        gates = []
        for gate, checks in GATES.items():
            statuses = [self.rows.get(c, {}).get("status", "NOT_EXECUTED") for c in checks]
            verdict = "FAIL" if "FAIL" in statuses else "BLOCKED" if "BLOCKED" in statuses else "NOT_EXECUTED" if "NOT_EXECUTED" in statuses or not statuses else "PASS"
            gates.append({"gate": gate, "verdict": verdict, "checks": dict(zip(checks, statuses))})
        passed = sum(1 for g in gates if g["verdict"] == "PASS")
        data = {"run": RUN, "project": PROJECT, "updated_utc": utc_now(), "gates": gates, "gates_passed": passed,
                "gates_total": len(gates), "production_ready": passed == len(gates), "checks": rows}
        (OUT / "acceptance-report.json").write_text(json.dumps(data, indent=2), encoding="utf-8")
        (OUT / "failed-tests.json").write_text(json.dumps([r for r in rows if r["status"] != "PASS"], indent=2), encoding="utf-8")
        with (OUT / "completion-register.csv").open("w", newline="", encoding="utf-8") as handle:
            writer = csv.DictWriter(handle, fieldnames=["check", "status", "detail", "seconds", "log", "gate", "updated_utc"])
            writer.writeheader()
            writer.writerows(rows)
        def cell(value):
            return "<td>" + html.escape(str(value)) + "</td>"
        table = "".join("<tr>" + "".join(cell(row.get(k, "")) for k in ("gate", "check", "status", "detail", "seconds", "log")) + "</tr>" for row in rows)
        gate_table = "".join("<tr>" + cell(g["gate"]) + cell(g["verdict"]) + "</tr>" for g in gates)
        (OUT / "acceptance-report.html").write_text(
            "<!doctype html><meta charset=utf-8><title>JobOS acceptance</title><h1>JobOS acceptance " + RUN + "</h1>"
            f"<p>Gates passed: {passed}/{len(gates)}</p><h2>Gates</h2><table border=1 cellpadding=6><tr><th>Gate</th><th>Verdict</th></tr>{gate_table}</table>"
            "<h2>Checks</h2><table border=1 cellpadding=6><tr><th>Gate</th><th>Check</th><th>Status</th><th>Detail</th><th>Seconds</th><th>Log</th></tr>"
            + table + "</table>", encoding="utf-8")


STATE = State()
if ARGS.resume:
    if not STATE.env:
        raise SystemExit(f"No resumable environment found in {OUT}")
    ENV = STATE.env
else:
    ENV = generate_env()
    STATE.env = ENV
    STATE.save_env()
    generate_compose(ENV)
DC = ["docker", "compose", "-f", ENV["JOBOS_TEST_COMPOSE_FILE"], "-p", PROJECT]
CHECKS = {}


def check(name, gate, deps=(), timeout=600, heavy=False):
    def decorate(fn):
        CHECKS[name] = {"fn": fn, "gate": gate, "deps": list(deps), "timeout": timeout, "heavy": heavy}
        return fn
    return decorate


def run(cmd, cwd=ROOT, timeout=600, log_name=None, env=None, input_text=None):
    log_path = EVIDENCE / (log_name or uuid.uuid4().hex[:10] + ".log")
    start = time.monotonic()
    try:
        with log_path.open("w", encoding="utf-8") as handle:
            result = subprocess.run(cmd, cwd=cwd, env=env or ENV, input=input_text, stdout=handle, stderr=subprocess.STDOUT,
                                    text=True, timeout=timeout * ARGS.timeout_factor)
        return result.returncode, log_path.name, time.monotonic() - start, log_path.read_text(encoding="utf-8", errors="replace")
    except (OSError, subprocess.TimeoutExpired) as exc:
        with log_path.open("a", encoding="utf-8") as handle:
            handle.write(f"\nRUNNER ERROR: {type(exc).__name__}: {exc}\n")
        return 1, log_path.name, time.monotonic() - start, str(exc)


def npm(*args):
    return (["cmd.exe", "/d", "/c", "npm.cmd"] if os.name == "nt" else ["npm"]) + list(args)


def command_check(cmd, cwd=ROOT, timeout=600, detail="", env=None):
    def fn():
        code, log, seconds, text = run(cmd, cwd, timeout, env=env)
        tail = " | ".join(line.strip() for line in text.strip().splitlines()[-4:] if line.strip())[:500]
        return ("PASS" if code == 0 else "FAIL", (detail + " | " if detail else "") + f"exit={code} {tail}", seconds, log)
    return fn


def resource_snapshot():
    try:
        available = subprocess.run(["powershell", "-NoProfile", "-Command",
                                    "[math]::Round((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory/1024)"],
                                   capture_output=True, text=True, timeout=30).stdout.strip()
    except Exception:
        available = "unknown"
    stats = subprocess.run(["docker", "stats", "--no-stream", "--format", "{{.Name}} {{.MemUsage}}"], capture_output=True, text=True, timeout=60)
    STATE.meta["resources"] = {"available_host_mib": available, "docker_stats": stats.stdout.strip(), "captured_utc": utc_now()}
    STATE.save()


@check("docker-engine", "G01 infrastructure isolation and health")
def docker_engine():
    return command_check(["docker", "info", "--format", "{{.ServerVersion}}"], timeout=120)()


@check("compose-config", "G01 infrastructure isolation and health", ["docker-engine"])
def compose_config():
    return command_check(DC + ["config", "--quiet"], timeout=120)()


@check("static-integration", "G16 security load production staging")
def static_integration():
    def fn():
        code1, log1, secs1, text1 = run([sys.executable, "scripts/audit-static.py"], timeout=300)
        code2, log2, secs2, text2 = run([sys.executable, "scripts/check-contract.py"], timeout=300)
        return ("PASS" if code1 == code2 == 0 else "FAIL", f"static={code1} contract={code2}", secs1 + secs2, log1 + "," + log2)
    return fn()


@check("frontend-install", "G16 security load production staging")
def frontend_install():
    return command_check(npm("ci"), cwd=ROOT / "frontend", timeout=1200)()


@check("frontend-build", "G16 security load production staging", ["frontend-install"])
def frontend_build():
    return command_check(npm("run", "build"), cwd=ROOT / "frontend", timeout=900)()


@check("frontend-lint", "G16 security load production staging", ["frontend-install"])
def frontend_lint():
    return command_check(npm("run", "lint"), cwd=ROOT / "frontend", timeout=600)()


@check("automation-install", "G16 security load production staging")
def automation_install():
    return command_check(npm("ci"), cwd=ROOT / "automation", timeout=1200)()


@check("automation-unit", "G16 security load production staging", ["automation-install"])
def automation_unit():
    return command_check(npm("run", "test:unit"), cwd=ROOT / "automation", timeout=600)()


@check("browser-install", "G08 local browser session persistence", ["automation-install"])
def browser_install():
    return command_check(npm("exec", "--", "playwright", "install", "chromium"), cwd=ROOT / "automation", timeout=1200)()


@check("stack-startup", "G01 infrastructure isolation and health", ["docker-engine", "compose-config", "browser-install"], timeout=2400)
def stack_startup():
    def fn():
        code, log, seconds, text = run(DC + ["up", "-d", "--wait", "--wait-timeout", "1800", "frontend", "mailhog"], timeout=2400)
        return ("PASS" if code == 0 else "FAIL", f"exit={code} project={PROJECT}", seconds, log)
    return fn()


@check("health-stability", "G01 infrastructure isolation and health", ["stack-startup"], timeout=300)
def health_stability():
    def fn():
        deadline = time.monotonic() + 120
        while time.monotonic() < deadline:
            code, log, seconds, text = run(DC + ["ps", "--format", "json"], timeout=60)
            if code != 0:
                return "FAIL", "docker compose ps failed", seconds, log
            try:
                services = [json.loads(line) for line in text.splitlines() if line.strip().startswith("{")]
            except json.JSONDecodeError:
                services = []
            running = [s for s in services if s.get("State") == "running"]
            healthy = [s for s in running if "healthy" in s.get("Status", "") or s.get("Health") == "healthy"]
            if len(running) >= 10 and len(healthy) >= 7:
                STATE.meta["service_health"] = services
                return "PASS", f"{len(running)} running, {len(healthy)} healthy", seconds, log
            time.sleep(5)
        return "FAIL", "services did not remain healthy", 120, log
    return fn()


@check("migrations-48", "G02 database migrations and upgrade path", ["stack-startup"])
def migrations_48():
    sql = ("SELECT CASE WHEN count(*) FILTER (WHERE NOT success)=0 AND count(*) FILTER (WHERE success AND version IS NOT NULL)=48 "
           "THEN 'PASS:48' ELSE 'FAIL:' || count(*) FILTER (WHERE success AND version IS NOT NULL) END FROM flyway_schema_history;")
    def fn():
        code, log, seconds, text = run(DC + ["exec", "-T", "postgres", "sh", "-ec",
                                             'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Atc ' + repr(sql)], timeout=300)
        ok = text.strip().startswith("PASS:48")
        return ("PASS" if ok else "FAIL", text.strip()[:400], seconds, log)
    return fn()


@check("migration-upgrade-43-48", "G02 database migrations and upgrade path", ["stack-startup"], timeout=2400)
def migration_upgrade():
    return command_check([sys.executable, "scripts/acceptance/migration_upgrade.py"], timeout=2400, detail="V43 baseline seeded then upgraded to V48")()


E2E_GATES = {
    "application-flow": "G12 application tracking followups", "ats-catalog": "G04 job discovery filtering dedupe persistence",
    "beast-preparation": "G07 Beast Mode queue to application", "desktop-session": "G08 local browser session persistence",
    "document-upload": "G09 forms documents receipts submission", "job-flow": "G03 registration login authorization isolation",
    "module-flow": "G13 AI provider reliability fallback", "navigation-guard": "G09 forms documents receipts submission",
    "profile-upload": "G05 resume extraction ATS tailoring", "resume-tailor-refresh": "G08 local browser session persistence",
    "saved-jobs-flow": "G12 application tracking followups", "submission-receipt": "G09 forms documents receipts submission",
}
for _file in sorted((ROOT / "automation" / "tests").glob("*.e2e.mjs")):
    _name = "e2e." + _file.stem
    _independent = _file.stem in ("desktop-session.e2e", "document-upload.e2e", "navigation-guard.e2e", "submission-receipt.e2e", "profile-upload.e2e", "ats-catalog.e2e")
    _deps = ["automation-unit", "browser-install"] + ([] if _independent else ["stack-startup", "migrations-48"])
    def _e2e_fn(path=_file):
        return command_check(["node", str(path)], cwd=ROOT / "automation", timeout=1500, detail="Playwright against controlled fixtures" if path.stem in ("desktop-session.e2e", "document-upload.e2e", "navigation-guard.e2e", "submission-receipt.e2e", "profile-upload.e2e", "ats-catalog.e2e") else "Playwright against isolated running application")()
    CHECKS[_name] = {"fn": _e2e_fn, "gate": E2E_GATES.get(_file.stem[:-4], "G16 security load production staging"), "deps": _deps, "timeout": 1500, "heavy": _file.stem == "beast-preparation.e2e"}


FUNCTIONAL = {
    "functional.auth-isolation": ("G03 registration login authorization isolation", ["stack-startup", "migrations-48"], "auth"),
    "functional.jobs-dedupe": ("G04 job discovery filtering dedupe persistence", ["stack-startup", "migrations-48"], "jobs"),
    "functional.resume-artifacts": ("G06 PDF and DOCX generation", ["stack-startup", "migrations-48"], "resume"),
    "functional.application-forms": ("G09 forms documents receipts submission", ["stack-startup", "migrations-48"], "applications"),
    "functional.recruiter-referral": ("G10 recruiter discovery referrals", ["stack-startup", "migrations-48"], "recruiter"),
    "functional.email-followups": ("G11 email sending reply tracking", ["stack-startup", "migrations-48"], "email"),
    "functional.career-intelligence": ("G14 interview prep career intelligence", ["stack-startup", "migrations-48"], "career"),
    "functional.ai-fallback": ("G13 AI provider reliability fallback", ["stack-startup", "migrations-48"], "ai"),
}
for _name, (_gate, _deps, _scenario) in FUNCTIONAL.items():
    def _functional_fn(scenario=_scenario):
        return command_check(["node", "scripts/acceptance/functional-suite.mjs", scenario], timeout=1200, detail="controlled isolated integration")()
    CHECKS[_name] = {"fn": _functional_fn, "gate": _gate, "deps": list(_deps), "timeout": 1200, "heavy": _scenario in ("resume", "ai", "career")}


for _name, _gate, _script, _deps in [
    ("reliability.worker-restart", "G15 failure injection backup recovery", "worker_restart.py", ["stack-startup", "e2e.module-flow.e2e"]),
    ("reliability.rabbitmq-recovery", "G15 failure injection backup recovery", "rabbitmq_recovery.py", ["stack-startup", "migrations-48"]),
    ("reliability.database-recovery", "G15 failure injection backup recovery", "database_recovery.py", ["stack-startup", "migrations-48"]),
    ("reliability.duplicate-events", "G15 failure injection backup recovery", "duplicate_events.py", ["stack-startup", "migrations-48"]),
    ("reliability.checkpoint-recovery", "G15 failure injection backup recovery", "checkpoint_recovery.py", ["stack-startup", "migrations-48"]),
    ("backup-restore", "G15 failure injection backup recovery", "backup_restore.py", ["stack-startup", "migrations-48"]),
    ("security.http", "G16 security load production staging", "security_http.py", ["stack-startup", "migrations-48"]),
    ("dependency-scan", "G16 security load production staging", "dependency_scan.py", ["automation-install"]),
    ("production-config", "G16 security load production staging", "production_config.py", ["docker-engine"]),
    ("staging-rollback", "G16 security load production staging", "staging_rollback.py", ["stack-startup", "production-config"]),
]:
    def _script_fn(script=_script):
        return command_check([sys.executable, "scripts/acceptance/" + script], timeout=1800, detail="automated isolated check")()
    CHECKS[_name] = {"fn": _script_fn, "gate": _gate, "deps": list(_deps), "timeout": 1800, "heavy": _name.startswith("reliability.")}


@check("controlled.recruiter-provider", "G10 recruiter discovery referrals", ["functional.recruiter-referral"])
def controlled_recruiter():
    return command_check([sys.executable, "scripts/acceptance/provider_fixture.py", "recruiter"], timeout=600, detail="controlled provider fixture, no external calls")()


@check("controlled.email-fixtures", "G11 email sending reply tracking", ["stack-startup", "functional.email-followups"])
def controlled_email():
    return command_check([sys.executable, "scripts/acceptance/provider_fixture.py", "email"], timeout=600, detail="MailHog and tracking fixture, no external delivery")()


@check("load-test", "G16 security load production staging", ["stack-startup", "migrations-48"], timeout=1800, heavy=True)
def load_test():
    return command_check(["k6", "run", "scripts/acceptance/load-test.js"], timeout=1800, detail="sequential k6 load against isolated API")()


@check("external.live-providers", "G16 security load production staging", ["controlled.recruiter-provider"])
def external_providers():
    return "BLOCKED", "No user consent or provider credentials; live discovery not attempted", 0, ""


@check("external.real-submission", "G16 security load production staging", ["stack-startup"])
def external_submission():
    return "BLOCKED", "Real employer submissions are prohibited by acceptance policy; controlled fixtures used instead", 0, ""


def select_targets():
    wanted = set()
    if ARGS.only:
        wanted = set(ARGS.only)
    elif ARGS.rerun_failed:
        wanted = {name for name, row in STATE.rows.items() if row["status"] != "PASS"}
    else:
        wanted = set(CHECKS)
    wanted -= set(ARGS.skip)
    ordered = []
    visiting = set()
    def visit(name):
        if name not in CHECKS or name in ordered or name in visiting:
            return
        visiting.add(name)
        for dep in CHECKS[name]["deps"]:
            if dep in wanted or ARGS.only:
                visit(dep)
        visiting.discard(name)
        ordered.append(name)
    for name in CHECKS:
        if name in wanted:
            visit(name)
    return ordered


def execute_order(order):
    for name in order:
        spec = CHECKS[name]
        row = STATE.rows.get(name, {})
        if row.get("status") == "PASS" and not (ARGS.rerun_failed and name in ARGS.only):
            print(f"SKIPPED     {name}: already PASS", flush=True)
            continue
        if name in ARGS.skip:
            continue
        bad = [dep for dep in spec["deps"] if STATE.rows.get(dep, {}).get("status") != "PASS"]
        if bad:
            STATE.record(name, "BLOCKED", "Prerequisites: " + ", ".join(bad), gate=spec["gate"])
            continue
        resource_snapshot()
        start = time.monotonic()
        STATE.record(name, "RUNNING", "resource-aware sequential execution", gate=spec["gate"])
        try:
            status, detail, seconds, log = spec["fn"]()
            if status not in STATUSES:
                status, detail, seconds, log = "FAIL", "invalid status returned", 0, ""
        except Exception as exc:
            status, detail, seconds, log = "FAIL", f"{type(exc).__name__}: {exc}", time.monotonic() - start, ""
        if status == "FAIL" and not log:
            log = name + ".error.txt"
            (EVIDENCE / log).write_text(str(detail), encoding="utf-8")
        STATE.record(name, status, str(detail), seconds, log, spec["gate"])


class ProviderFixture(BaseHTTPRequestHandler):
    def do_GET(self):
        parsed = urlparse(self.path)
        if parsed.path == "/v2/domain-search":
            query = parse_qs(parsed.query)
            domain = query.get("domain", ["example.test"])[0]
            body = json.dumps({"data": {"emails": [{
                "value": f"controlled-recruiter@{domain}",
                "first_name": "Controlled", "last_name": "Recruiter",
                "position": "Engineering Manager", "confidence": 92,
                "verification": {"status": "valid"},
                "linkedin": f"https://www.linkedin.com/in/controlled-{domain.split('.')[0]}",
            }]}}).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            return
        self.send_error(404)

    def log_message(self, *_args):
        return


def start_provider_fixture():
    port = int(urlparse(ENV["HUNTER_BASE_URL"]).port)
    server = ThreadingHTTPServer(("0.0.0.0", port), ProviderFixture)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


def main():
    print(f"Acceptance run {RUN}; isolated project {PROJECT}; evidence {OUT}", flush=True)
    fixture = start_provider_fixture()
    resource_snapshot()
    execute_order(select_targets())
    if ARGS.cleanup:
        code, log, seconds, text = run(DC + ["down", "--remove-orphans", "--volumes"], timeout=600)
        STATE.record("isolated-cleanup", "PASS" if code == 0 else "FAIL", f"exit={code}", seconds, log, "G01 infrastructure isolation and health")
    STATE.report()
    gates = STATE.rows
    print("Report:", OUT, flush=True)
    print("Gates:", STATE.rows.get("gates_passed", ""), flush=True)
    return 0 if all(row["status"] in ("PASS", "NOT_EXECUTED", "BLOCKED") for row in gates.values()) and not any(row["status"] == "FAIL" for row in gates.values()) else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    finally:
        STATE.report()
