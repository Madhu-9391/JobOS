-- Keep application packets tied to the run that created them so confirmed automatic
-- submissions can update that run's counters exactly once in the submission transaction.
ALTER TABLE applications
    ADD COLUMN IF NOT EXISTS beast_mode_run_id UUID REFERENCES beast_mode_runs(id) ON DELETE SET NULL;

CREATE INDEX IF NOT EXISTS idx_applications_beast_mode_run
    ON applications (beast_mode_run_id)
    WHERE beast_mode_run_id IS NOT NULL;
