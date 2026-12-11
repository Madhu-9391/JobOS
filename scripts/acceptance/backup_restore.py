import pathlib
import subprocess
import time

from common import ROOT, STATE, compose, psql

out = ROOT / "verification" / ("acceptance-" + STATE["JOBOS_TEST_PROJECT"].replace("jobos-acceptance-", "")) / "evidence"
out.mkdir(parents=True, exist_ok=True)
dump = out / "backup-restore.dump"
with dump.open("wb") as handle:
    result = subprocess.run(compose_cmd := ["docker", "compose", "-f", STATE["JOBOS_TEST_COMPOSE_FILE"], "-p", STATE["JOBOS_TEST_PROJECT"],
                                            "exec", "-T", "postgres", "pg_dump", "-Fc", "-U", STATE["POSTGRES_USER"], "-d", STATE["POSTGRES_DB"]],
                            cwd=ROOT, stdout=handle, stderr=subprocess.PIPE)
assert result.returncode == 0, result.stderr.decode()
assert dump.stat().st_size > 10000, dump.stat().st_size
source_users = int(psql("SELECT count(*) FROM users;"))

name = STATE["JOBOS_TEST_PROJECT"] + "-restore-db"
network = STATE["JOBOS_TEST_PROJECT"] + "_jobos-net"
subprocess.run(["docker", "rm", "-f", name], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
started = subprocess.run(["docker", "run", "-d", "--name", name, "--network", network,
                          "-e", "POSTGRES_DB=" + STATE["POSTGRES_DB"],
                          "-e", "POSTGRES_USER=" + STATE["POSTGRES_USER"],
                          "-e", "POSTGRES_PASSWORD=" + STATE["POSTGRES_PASSWORD"],
                          "pgvector/pgvector:pg16"], capture_output=True, text=True)
assert started.returncode == 0, started.stderr
try:
    healthy = False
    for _ in range(60):
        probe = subprocess.run(["docker", "exec", name, "pg_isready", "-U", STATE["POSTGRES_USER"], "-d", STATE["POSTGRES_DB"]],
                               capture_output=True)
        if probe.returncode == 0:
            healthy = True
            break
        time.sleep(2)
    assert healthy, "restore database did not become ready"
    subprocess.run(["docker", "exec", name, "sh", "-c", "psql -U \"$POSTGRES_USER\" -d \"$POSTGRES_DB\" -c 'CREATE EXTENSION IF NOT EXISTS vector; CREATE EXTENSION IF NOT EXISTS pg_trgm; CREATE EXTENSION IF NOT EXISTS pgcrypto;'"], check=True)
    with dump.open("rb") as handle:
        restored = subprocess.run(["docker", "exec", "-i", name, "pg_restore", "--clean", "--if-exists", "--no-owner",
                                   "-U", STATE["POSTGRES_USER"], "-d", STATE["POSTGRES_DB"]],
                                  stdin=handle, capture_output=True)
    assert restored.returncode == 0, restored.stderr.decode()[-2000:]
    restored_users = subprocess.run(["docker", "exec", name, "psql", "-At", "-U", STATE["POSTGRES_USER"], "-d", STATE["POSTGRES_DB"],
                                     "-c", "SELECT count(*) FROM users;"], capture_output=True, text=True, check=True).stdout.strip()
    assert int(restored_users) == source_users, f"user counts differ: {source_users} vs {restored_users}"
    migrations = subprocess.run(["docker", "exec", name, "psql", "-At", "-U", STATE["POSTGRES_USER"], "-d", STATE["POSTGRES_DB"],
                                 "-c", "SELECT count(*) FROM flyway_schema_history WHERE success AND version IS NOT NULL;"],
                                capture_output=True, text=True, check=True).stdout.strip()
    assert migrations == "46", migrations
    print(f"PASS: pg_dump backup restored into separate disposable PostgreSQL container; users={restored_users}, migrations={migrations}")
finally:
    subprocess.run(["docker", "rm", "-f", "-v", name], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
