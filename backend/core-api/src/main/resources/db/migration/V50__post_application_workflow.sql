CREATE UNIQUE INDEX uq_copilot_unverified_job
 ON application_copilot_sessions(user_id,job_id)
 WHERE session_type='APPLICATION' AND status='SUBMISSION_UNVERIFIED';
CREATE TABLE post_application_tasks (
 application_id UUID PRIMARY KEY REFERENCES applications(id) ON DELETE CASCADE,
 state VARCHAR(20) NOT NULL DEFAULT 'QUEUED' CHECK (state IN ('QUEUED','RUNNING','DONE','REVIEW')),
 outcome VARCHAR(100),
 created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
 updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_post_application_queue ON post_application_tasks(state,created_at);
