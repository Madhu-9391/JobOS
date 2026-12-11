ALTER TABLE beast_mode_runs DROP CONSTRAINT chk_beast_mode_runs_status;
ALTER TABLE beast_mode_runs ADD CONSTRAINT chk_beast_mode_runs_status
    CHECK (status IN ('DISCOVERING', 'RUNNING', 'COMPLETED', 'FAILED'));
ALTER TABLE beast_mode_runs ADD COLUMN discovery_run_ids uuid[] NOT NULL DEFAULT '{}';
ALTER TABLE beast_mode_runs ADD COLUMN queued_at timestamptz;
CREATE UNIQUE INDEX idx_beast_one_discovering_per_user ON beast_mode_runs(user_id) WHERE status = 'DISCOVERING';
