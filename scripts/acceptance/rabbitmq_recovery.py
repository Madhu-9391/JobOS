from common import compose, ok, register, wait_for_service, upload_master_resume

print("Stopping RabbitMQ to test interruption recovery")
compose("stop", "rabbitmq")
wait_for_service("rabbitmq", healthy=False)
email, _, token = register("rabbitmq-recovery")
upload_master_resume(token)
run = ok("POST", "/api/beast-mode/run", token=token)
assert run.get("id"), run
print("Restarting RabbitMQ")
compose("start", "rabbitmq")
wait_for_service("rabbitmq", healthy=True, timeout=420)
compose("exec", "-T", "rabbitmq", "rabbitmq-diagnostics", "-q", "ping", check=True)
runs = ok("GET", "/api/beast-mode/runs", token=token)
assert any(item.get("id") == run["id"] for item in runs), "run history lost during RabbitMQ interruption"
print("PASS: RabbitMQ interrupted, API accepted work, broker recovered, run history persisted")
