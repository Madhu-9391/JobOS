ALTER TABLE discovery_runs
    ADD COLUMN scoring_status VARCHAR(40) NOT NULL DEFAULT 'NOT_REQUESTED',
    ADD COLUMN scored_jobs INT NOT NULL DEFAULT 0,
    ADD COLUMN scoring_error VARCHAR(500);

ALTER TABLE discovery_runs
    ADD CONSTRAINT chk_discovery_run_scoring_status
    CHECK (scoring_status IN ('NOT_REQUESTED', 'PENDING', 'RUNNING', 'COMPLETED', 'SKIPPED_NO_MASTER_RESUME', 'FAILED'));
