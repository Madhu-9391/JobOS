import json
import time
import uuid

from common import compose, ok, psql, register, upload_master_resume

email, _, token = register("duplicate-events")
upload_master_resume(token)
run = ok("POST", "/api/beast-mode/run", token=token)
run_id = run["id"]
user_id = psql(f"SELECT id FROM users WHERE email='{email}';")
if not user_id:
    raise AssertionError(f"user id not found for {email}")
job_title = "Duplicate Event Fixture " + uuid.uuid4().hex[:8]
job = ok("POST", "/api/jobs/manual", token=token, body={
    "title": job_title, "company": "Duplicate Fixture Co",
    "description": "Java Spring Boot PostgreSQL REST API role",
    "applyUrl": "https://employer.example.test/duplicate",
})
job_id = job["id"]
psql(f"""INSERT INTO job_matches (user_id, job_id, ats_score, keyword_score, semantic_score, fit_score, resume_match_pct, priority)
         SELECT '{user_id}', '{job_id}', 90, 50, 25, 15, 90, 'GREEN'
         ON CONFLICT (user_id, job_id) DO UPDATE SET ats_score=90, status='NEW';""")
psql(f"UPDATE beast_mode_runs SET status='RUNNING' WHERE id='{run_id}';")
psql(f"INSERT INTO beast_workflow_events (run_id, user_id, job_id, attempt, stage) VALUES ('{run_id}', '{user_id}', '{job_id}', 1, 'CLAIMED');")
duplicate = compose("exec", "-T", "postgres", "sh", "-c",
                    'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Atc ' + json.dumps(
                        f"INSERT INTO beast_workflow_events (run_id, user_id, job_id, attempt, stage) VALUES ('{run_id}', '{user_id}', '{job_id}', 1, 'CLAIMED');"),
                    check=False)
assert duplicate.returncode != 0, "duplicate workflow event must be rejected by the unique constraint"
assert "unique" in (duplicate.stderr + duplicate.stdout).lower(), (duplicate.stdout, duplicate.stderr)
first = ok("GET", "/api/applications", token=token)
second = ok("POST", "/api/applications", token=token, body={"jobId": job_id})
third = ok("GET", "/api/applications", token=token)
assert len(second["id"]) == 36
assert len(third) == len(first) + 1
constraint = psql("SELECT count(*) FROM pg_constraint WHERE conrelid='beast_workflow_events'::regclass AND contype='u';")
assert int(constraint) >= 1
print("PASS: duplicate workflow event rejected by database constraint; application duplicate guard verified")
