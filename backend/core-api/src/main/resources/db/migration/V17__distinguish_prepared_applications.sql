-- Do not label generated application packets as submitted applications.
ALTER TABLE applications DROP CONSTRAINT IF EXISTS chk_applications_stage;
ALTER TABLE applications ALTER COLUMN applied_at DROP NOT NULL;
ALTER TABLE applications ADD CONSTRAINT chk_applications_stage CHECK (stage IN (
    'PREPARED', 'APPLIED', 'OA', 'ASSIGNMENT', 'HR_ROUND', 'TECHNICAL',
    'MANAGER_ROUND', 'OFFER', 'REJECTED', 'GHOSTED'
));

ALTER TABLE job_matches DROP CONSTRAINT IF EXISTS chk_job_matches_status;
ALTER TABLE job_matches ADD CONSTRAINT chk_job_matches_status CHECK (
    status IN ('NEW', 'BOOKMARKED', 'HIDDEN', 'PREPARED', 'MANUAL_REVIEW', 'APPLIED')
);
CREATE INDEX IF NOT EXISTS idx_applications_user_stage_activity
    ON applications (user_id, stage, last_activity_at DESC);
