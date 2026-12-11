import json
import time

from common import compose, ok, register, upload_master_resume, wait_for_service

print("Terminating automation worker with SIGTERM")
compose("kill", "-s", "TERM", "automation")
time.sleep(2)
print("Restarting automation worker")
compose("up", "-d", "--no-recreate", "automation")
wait_for_service("automation", healthy=True, timeout=420)
email, _, token = register("worker-restart")
upload_master_resume(token)
payload = ok("POST", "/api/beast-mode/run", token=token)
assert payload.get("id"), payload
assert "status" in payload, payload
output = compose("ps", "--format", "json").stdout
rows = [json.loads(line) for line in output.splitlines() if line.strip()]
automation = [row for row in rows if row.get("Service") == "automation"]
assert len(automation) == 1, f"expected one automation container, got {len(automation)}"
print("PASS: worker terminated, restarted, healthy, and accepted a new Beast Mode run")
