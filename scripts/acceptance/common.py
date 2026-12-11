import json
import os
import pathlib
import subprocess
import time
import urllib.error
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parents[2]
_candidates = sorted((ROOT / "verification").glob("acceptance-*/environment.json"), key=lambda p: p.stat().st_mtime, reverse=True)
STATE = json.loads(_candidates[0].read_text(encoding="utf-8"))
ENV = {**os.environ, **STATE}
DC = ["docker", "compose", "-f", STATE["JOBOS_TEST_COMPOSE_FILE"], "-p", STATE["JOBOS_TEST_PROJECT"]]
API = STATE["JOBOS_PUBLIC_BASE_URL"].replace("localhost", "127.0.0.1")


def run(args, input_text=None, check=True, timeout=1800):
    result = subprocess.run(args, cwd=ROOT, env=ENV, input=input_text, text=True, capture_output=True, timeout=timeout)
    if check and result.returncode != 0:
        raise RuntimeError(f"{' '.join(args)} failed ({result.returncode}): {result.stdout}\n{result.stderr}")
    return result


def compose(*args, input_text=None, check=True):
    return run(DC + list(args), input_text=input_text, check=check)


def psql(statement, check=True):
    normalized = " ".join(str(statement).split())
    result = compose("exec", "-T", "postgres", "sh", "-c",
                     'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Atc ' + json.dumps(normalized),
                     check=check)
    return result.stdout.strip()


def api(method, path, token=None, body=None):
    data = json.dumps(body).encode() if body is not None else None
    headers = {"Content-Type": "application/json"} if data else {}
    if token:
        headers["Authorization"] = "Bearer " + token
    request = urllib.request.Request(API + path, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=120) as response:
            text = response.read().decode()
            return response.status, json.loads(text) if text else None
    except urllib.error.HTTPError as error:
        return error.code, error.read().decode()


def ok(method, path, token=None, body=None):
    status, payload = api(method, path, token, body)
    if not 200 <= status < 300:
        raise AssertionError(f"{method} {path} returned {status}: {payload}")
    return payload


def register(prefix="acceptance"):
    import uuid
    email = f"{prefix}-{uuid.uuid4()}@example.test"
    password = "Acceptance-9-" + uuid.uuid4().hex
    payload = ok("POST", "/api/auth/register", body={"fullName": "Reliability Fixture", "email": email, "password": password})
    return email, password, payload["accessToken"]


def upload_master_resume(token):
    ok("POST", "/api/resumes/master", token=token, body={"rawText": "Master resume for recovery testing with sufficient length to pass validation constraints."})


def wait_for_service(name, healthy=True, timeout=300):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        output = compose("ps", "--format", "json").stdout
        rows = [json.loads(line) for line in output.splitlines() if line.strip()]
        service = next((row for row in rows if row.get("Service") == name), None)
        if healthy and service and service.get("State") == "running" and "healthy" in service.get("Status", "") and service.get("Health") == "healthy":
            return
        if not healthy and (not service or service.get("State") != "running"):
            return
        time.sleep(3)
    raise AssertionError(f"{name} did not become {'healthy' if healthy else 'stopped'}")
