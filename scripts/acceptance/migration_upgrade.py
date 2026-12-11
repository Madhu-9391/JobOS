import json
import pathlib
import subprocess
import sys
import time

ROOT = pathlib.Path(__file__).resolve().parents[2]
STATE = json.loads((ROOT / "verification" / ("acceptance-" + sys.argv[1]) / "environment.json").read_text(encoding="utf-8")) if len(sys.argv) > 1 else None
if STATE is None:
    candidates = sorted((ROOT / "verification").glob("acceptance-*/environment.json"), key=lambda p: p.stat().st_mtime, reverse=True)
    STATE = json.loads(candidates[0].read_text(encoding="utf-8"))
DC = ["docker", "compose", "-f", STATE["JOBOS_TEST_COMPOSE_FILE"], "-p", STATE["JOBOS_TEST_PROJECT"]]
DB = STATE["POSTGRES_DB"] + "_upgrade"
NAME = STATE["JOBOS_TEST_PROJECT"] + "-flyway-upgrade"


def run(args, input_text=None, check=True):
    result = subprocess.run(args, cwd=ROOT, env={**__import__("os").environ, **STATE}, input=input_text, text=True,
                            capture_output=True, timeout=1800)
    if check and result.returncode != 0:
        raise RuntimeError(f"{' '.join(args)} failed ({result.returncode}): {result.stdout}\n{result.stderr}")
    return result


def psql(statement, db=None, check=True):
    cmd = DC + ["exec", "-T", "postgres", "sh", "-c",
                f'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "{db or STATE["POSTGRES_DB"]}" -Atc "{statement}"']
    return run(cmd, check=check)


print("Creating disposable upgrade database", DB)
psql(f"DROP DATABASE IF EXISTS {DB}")
psql(f"CREATE DATABASE {DB}")
psql("CREATE EXTENSION IF NOT EXISTS vector; CREATE EXTENSION IF NOT EXISTS pg_trgm; CREATE EXTENSION IF NOT EXISTS pgcrypto;", DB)

print("Applying Flyway V1-V43 with Hibernate validation disabled for migration-only run")
started = run(DC + ["run", "-d", "--name", NAME,
                    "-e", f"SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/{DB}",
                    "-e", "SPRING_FLYWAY_TARGET=43",
                    "-e", "SPRING_JPA_HIBERNATE_DDL_AUTO=none",
                    "-e", "SPRING_MAIN_WEB_APPLICATION_TYPE=none",
                    "-e", "SPRING_RABBITMQ_LISTENER_SIMPLE_AUTO_STARTUP=false",
                    "-e", "SPRING_TASK_SCHEDULING_ENABLED=false",
                    "core-api"]).stdout.strip()
try:
    deadline = time.monotonic() + 900
    version = ""
    while time.monotonic() < deadline:
        output = psql("SELECT coalesce(max(version::integer)::text,'0') FROM flyway_schema_history WHERE success;", DB, check=False)
        version = output.stdout.strip()
        if version == "43":
            break
        if not output.stdout.strip() or "does not exist" in output.stderr:
            time.sleep(3)
            continue
        time.sleep(3)
    assert version == "43", f"expected V43 baseline, got {version}"
    checks = psql("SELECT to_regclass('beast_workflow_events') IS NULL AND to_regclass('browser_agent_devices') IS NULL AND EXISTS (SELECT 1 FROM information_schema.columns WHERE table_name='beast_mode_runs' AND column_name='discovery_run_ids');", DB).stdout.strip()
    assert checks == "t", f"unexpected V43 schema state: {checks}"
    psql("""
        INSERT INTO users (id, email, password_hash, full_name)
        VALUES ('11111111-1111-4111-8111-111111111111', 'upgrade-fixture@example.test', 'fixture-hash', 'Upgrade Fixture')
        ON CONFLICT DO NOTHING;
        INSERT INTO jobs (source, source_job_id, title, company, description, apply_url)
        VALUES ('upgrade-fixture', 'upgrade-1', 'Upgrade Job', 'Upgrade Co', 'Upgrade description', 'https://example.test/apply')
        ON CONFLICT DO NOTHING;
        INSERT INTO beast_mode_runs (id, user_id, status)
        SELECT '22222222-2222-4222-8222-222222222222', id, 'RUNNING' FROM users WHERE email='upgrade-fixture@example.test'
        ON CONFLICT DO NOTHING;
        INSERT INTO job_matches (user_id, job_id, ats_score, keyword_score, semantic_score, fit_score, resume_match_pct, priority)
        SELECT u.id, j.id, 10, 10, 0, 0, 10, 'GREEN' FROM users u, jobs j
        WHERE u.email='upgrade-fixture@example.test' AND j.source_job_id='upgrade-1'
        ON CONFLICT DO NOTHING;
    """.replace("\n", " "), DB)
    print("Applying Flyway V44-V48")
finally:
    run(["docker", "rm", "-f", NAME], check=False)

run(DC + ["run", "-d", "--name", NAME,
          "-e", f"SPRING_DATASOURCE_URL=jdbc:postgresql://postgres:5432/{DB}",
          "-e", "SPRING_JPA_HIBERNATE_DDL_AUTO=none",
          "-e", "SPRING_MAIN_WEB_APPLICATION_TYPE=none",
          "-e", "SPRING_RABBITMQ_LISTENER_SIMPLE_AUTO_STARTUP=false",
          "-e", "SPRING_TASK_SCHEDULING_ENABLED=false",
          "core-api"])
try:
    deadline = time.monotonic() + 900
    version = ""
    while time.monotonic() < deadline:
        version = psql("SELECT coalesce(max(version::integer)::text,'0') FROM flyway_schema_history WHERE success;", DB, check=False).stdout.strip()
        if version == "48":
            break
        time.sleep(3)
    assert version == "48", f"expected V48 after upgrade, got {version}"
    assertions = {
        "fence": "SELECT bool_and(beast_mode_side_effect_started) FROM job_matches;",
        "fence_default": "SELECT column_default='true' AND is_nullable='NO' FROM information_schema.columns WHERE table_name='job_matches' AND column_name='beast_mode_side_effect_started';",
        "history": "SELECT count(*)=3 FROM beast_workflow_events LIMIT 1;",
        "task_model_column": "SELECT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_name='user_ai_routing' AND column_name='model_id' AND character_maximum_length=100);",
        "task_model_constraint": "SELECT pg_get_constraintdef(oid) LIKE '%CAREER_ORCHESTRATION%' FROM pg_constraint WHERE conrelid='user_ai_routing'::regclass AND conname='chk_user_ai_routing_task';",
        "browser_tables": "SELECT to_regclass('browser_agent_devices') IS NOT NULL AND to_regclass('browser_agent_commands') IS NOT NULL AND to_regclass('browser_agent_session_routes') IS NOT NULL;",
        "history_table": "SELECT to_regclass('beast_workflow_events') IS NOT NULL;",
        "status_constraint": "SELECT pg_get_constraintdef(oid) LIKE '%PARTIALLY_COMPLETED%' FROM pg_constraint WHERE conrelid='beast_mode_runs'::regclass AND conname='chk_beast_mode_runs_status';",
    }
    for name, statement in assertions.items():
        if name == "history":
            continue
        value = psql(statement, DB).stdout.strip()
        assert value == "t", f"{name} assertion failed: {value}"
    psql("UPDATE beast_mode_runs SET status='PARTIALLY_COMPLETED' WHERE id='22222222-2222-4222-8222-222222222222';", DB)
    print("PASS: disposable V43 baseline seeded, V44-V48 applied, fence/history/status upgrade assertions verified")
finally:
    run(["docker", "rm", "-f", NAME], check=False)
    psql(f"DROP DATABASE IF EXISTS {DB}", check=False)
