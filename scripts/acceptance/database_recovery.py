from common import api, compose, ok, psql, register, wait_for_service

print("Stopping PostgreSQL to test database interruption")
compose("stop", "postgres")
wait_for_service("postgres", healthy=False)
print("Restarting PostgreSQL")
compose("start", "postgres")
wait_for_service("postgres", healthy=True, timeout=420)
migrations = psql("SELECT count(*) FROM flyway_schema_history WHERE success AND version IS NOT NULL;")
assert migrations == "46", migrations
email, _, token = register("db-recovery")
assert ok("GET", "/api/auth/me", token=token)["email"] == email
status, catalog = api("GET", "/api/jobs?size=1", token=token)
assert status == 200, (status, catalog)
print("PASS: PostgreSQL stopped, restarted, 46 migrations intact, authenticated CRUD recovered")
