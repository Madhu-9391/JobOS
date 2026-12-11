-- A profile-sync browser session is owned by a user and resume, but not by a job application.
ALTER TABLE application_copilot_sessions ALTER COLUMN job_id DROP NOT NULL;
ALTER TABLE application_copilot_sessions
    ADD COLUMN IF NOT EXISTS session_type VARCHAR(32) NOT NULL DEFAULT 'APPLICATION';
ALTER TABLE application_copilot_sessions
    ADD CONSTRAINT chk_copilot_session_type CHECK (session_type IN ('APPLICATION', 'PROFILE_RESUME_SYNC'));
