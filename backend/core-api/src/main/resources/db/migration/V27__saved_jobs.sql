CREATE TABLE saved_jobs (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    job_id      UUID NOT NULL REFERENCES jobs(id) ON DELETE CASCADE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_saved_jobs_user_job UNIQUE (user_id, job_id)
);

CREATE INDEX idx_saved_jobs_user_created ON saved_jobs (user_id, created_at DESC);

INSERT INTO saved_jobs (user_id, job_id)
SELECT user_id, job_id
FROM job_matches
WHERE status = 'BOOKMARKED'
ON CONFLICT (user_id, job_id) DO NOTHING;
