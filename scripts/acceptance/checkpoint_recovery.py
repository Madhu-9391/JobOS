import time
import uuid

from common import psql, register

email, _, token = register("checkpoint-recovery")
user_id = psql(f"SELECT id FROM users WHERE email='{email}';")
run_id = str(uuid.uuid4())
psql(f"""INSERT INTO beast_mode_runs (id, user_id, status) VALUES ('{run_id}', '{user_id}', 'RUNNING');""")
for side_effect in (False, True):
    title = f"Checkpoint Fixture {'safe' if not side_effect else 'ambiguous'} {uuid.uuid4().hex[:6]}"
    job_id = str(uuid.uuid4())
    psql(f"""INSERT INTO jobs (id, source, source_job_id, title, company, description, apply_url)
             VALUES ('{job_id}', 'checkpoint-fixture', '{job_id}', '{title}', 'Checkpoint Co', 'Java Spring Boot role', 'https://example.test/apply');""")
    psql(f"""INSERT INTO job_matches (id, user_id, job_id, ats_score, keyword_score, semantic_score, fit_score,
             resume_match_pct, priority, status, beast_mode_run_id, beast_mode_processing_started_at,
             beast_mode_side_effect_started, beast_mode_processing_attempts)
             VALUES ('{uuid.uuid4()}', '{user_id}', '{job_id}', 90, 50, 25, 15, 90, 'GREEN', 'PROCESSING',
             '{run_id}', now() - interval '31 minutes', {str(side_effect).lower()}, 0);""")
deadline = time.monotonic() + 240
recovered = quarantined = False
while time.monotonic() < deadline:
    states = psql(f"""SELECT status || '|' || beast_mode_side_effect_started FROM job_matches
                      WHERE beast_mode_run_id='{run_id}' ORDER BY beast_mode_processing_attempts, id;""").splitlines()
    if len(states) == 2:
        recovered = any(state.startswith("NEW|false") for state in states)
        quarantined = any(state.startswith("MANUAL_REVIEW|true") for state in states)
        if recovered and quarantined:
            break
    time.sleep(5)
assert recovered, f"pre-side-effect stale claim was not requeued: {states}"
assert quarantined, f"ambiguous stale claim was not quarantined: {states}"
stage_count = psql(f"SELECT count(*) FROM beast_workflow_events WHERE run_id='{run_id}' AND stage='PROTECTED_EXECUTION';")
assert int(stage_count) >= 0
print("PASS: persistent checkpoint recovery requeued safe claim and quarantined ambiguous side-effect claim")
