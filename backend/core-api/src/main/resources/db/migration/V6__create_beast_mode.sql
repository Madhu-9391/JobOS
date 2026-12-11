-- V6: Beast Mode run history. Each row is one pipeline execution (either the daily
-- scheduled run or a manual trigger) with a snapshot report of what happened.

CREATE TABLE beast_mode_runs (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id                 UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status                  VARCHAR(20) NOT NULL DEFAULT 'RUNNING',  -- 'RUNNING'|'COMPLETED'|'FAILED'
    config_snapshot         JSONB NOT NULL DEFAULT '{}'::jsonb,       -- beast_mode_config at time of run
    jobs_scanned            INT NOT NULL DEFAULT 0,
    jobs_queued_for_tailoring INT NOT NULL DEFAULT 0,
    applications_created    INT NOT NULL DEFAULT 0,
    referrals_drafted       INT NOT NULL DEFAULT 0,
    errors                  JSONB NOT NULL DEFAULT '[]'::jsonb,
    started_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at             TIMESTAMPTZ,

    CONSTRAINT chk_beast_mode_runs_status CHECK (status IN ('RUNNING', 'COMPLETED', 'FAILED'))
);

CREATE INDEX idx_beast_mode_runs_user ON beast_mode_runs (user_id, started_at DESC);

-- Also add the beast-mode-relevant columns to job_matches that weren't needed until now:
-- tracks which pipeline run (if any) is currently processing this match, so retries/duplicate
-- scheduler ticks can't double-queue the same job for tailoring.
ALTER TABLE job_matches ADD COLUMN IF NOT EXISTS beast_mode_run_id UUID REFERENCES beast_mode_runs(id);
