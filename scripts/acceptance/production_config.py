import json
import os
import subprocess

from common import ROOT, STATE

env = {**os.environ, **STATE}
env.update({
    "DOMAIN": "jobos-acceptance.example.org",
    "JOBOS_COOKIE_SECURE": "true",
    "JOBOS_PRODUCTION_MODE": "true",
    "SMTP_HOST": "smtp.example.org",
    "SMTP_PORT": "587",
    "SMTP_USERNAME": "acceptance-fixture",
    "SMTP_PASSWORD": "acceptance-fixture",
    "SMTP_AUTH": "true",
    "SMTP_STARTTLS": "true",
    "JOBOS_PUBLIC_BASE_URL": "https://jobos-acceptance.example.org",
    "AUTOMATION_BASE_URL": "http://automation:3100",
    "JWT_SECRET": STATE["JWT_SECRET"],
    "JOBOS_ENCRYPTION_KEY": STATE["JOBOS_ENCRYPTION_KEY"],
    "POSTGRES_PASSWORD": STATE["POSTGRES_PASSWORD"],
    "RABBITMQ_PASSWORD": STATE["RABBITMQ_PASSWORD"],
    "MINIO_ROOT_PASSWORD": STATE["MINIO_ROOT_PASSWORD"],
    "COMPOSE_ENV_FILES": "",
    "COMPOSE_DISABLE_ENV_FILE": "1",
})
config = subprocess.run(["docker", "compose", "-f", "docker-compose.yml", "-f", "docker-compose.prod.yml", "config", "--format", "json"],
                        cwd=ROOT, env=env, capture_output=True, text=True, timeout=300)
assert config.returncode == 0, config.stderr
parsed = json.loads(config.stdout)
preflight = subprocess.run(["python", "scripts/production-preflight.py"], cwd=ROOT, input=config.stdout,
                           capture_output=True, text=True, timeout=300)
assert preflight.returncode == 0, preflight.stderr
source_check = subprocess.run(["python", "scripts/check-compose-source.py"], cwd=ROOT, capture_output=True, text=True, timeout=300)
assert source_check.returncode == 0, source_check.stdout + source_check.stderr
print("PASS: production Compose config, source policy and preflight checks passed with non-deployed fixture values")
print("NOTE: real staging deployment requires a public domain, TLS and operator secrets; no production host was modified")
