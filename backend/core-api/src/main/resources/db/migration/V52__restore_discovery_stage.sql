ALTER TABLE beast_mode_runs DROP CONSTRAINT chk_beast_mode_runs_status;
ALTER TABLE beast_mode_runs ADD CONSTRAINT chk_beast_mode_runs_status
    CHECK (status IN ('DISCOVERING', 'RUNNING', 'COMPLETED', 'PARTIALLY_COMPLETED', 'FAILED'));
