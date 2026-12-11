-- Make Beast Mode worker claims atomic and recoverable after worker crashes.
-- Existing installations may have either an explicitly named or PostgreSQL-generated
-- CHECK constraint for JobMatch.status; remove the old status constraint by definition.
DO $$
DECLARE
    status_constraint RECORD;
BEGIN
    FOR status_constraint IN
        SELECT conname
          FROM pg_constraint
         WHERE conrelid = 'job_matches'::regclass
           AND contype = 'c'
           AND pg_get_constraintdef(oid) ILIKE '%status%'
    LOOP
        EXECUTE format('ALTER TABLE job_matches DROP CONSTRAINT %I', status_constraint.conname);
    END LOOP;
END $$;

ALTER TABLE job_matches
    ADD CONSTRAINT chk_job_matches_status CHECK (
        status IN ('NEW', 'PROCESSING', 'BOOKMARKED', 'HIDDEN', 'PREPARED', 'MANUAL_REVIEW', 'APPLIED')
    );

ALTER TABLE job_matches
    ADD COLUMN IF NOT EXISTS beast_mode_processing_started_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS beast_mode_processing_attempts INT NOT NULL DEFAULT 0;

ALTER TABLE job_matches
    ADD CONSTRAINT chk_job_matches_beast_mode_processing_attempts
        CHECK (beast_mode_processing_attempts >= 0);

CREATE INDEX IF NOT EXISTS idx_job_matches_beast_mode_processing_lease
    ON job_matches (beast_mode_processing_started_at)
    WHERE status = 'PROCESSING';
