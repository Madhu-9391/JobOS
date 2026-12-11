ALTER TABLE discovery_runs ADD COLUMN next_action_at timestamptz NOT NULL DEFAULT now();

CREATE INDEX idx_discovery_work_due ON discovery_runs(next_action_at, created_at)
    WHERE status IN ('REQUESTED', 'RUNNING', 'FETCHING')
       OR (status = 'SUCCEEDED' AND scoring_status IN ('PENDING', 'RUNNING'));
