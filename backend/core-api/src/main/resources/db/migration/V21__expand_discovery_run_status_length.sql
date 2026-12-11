-- PREVIEW_NO_VALID_JOBS is a descriptive state longer than the original VARCHAR(20).
ALTER TABLE discovery_sources ALTER COLUMN last_run_status TYPE VARCHAR(40);
