-- V10: Interview prep - tailored mock interview questions generated asynchronously by the
-- interview-coach agent (Module 13's third agent, same shape as resume-tailor/cover-letter).

CREATE TABLE interview_prep (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id         UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    job_id          UUID NOT NULL REFERENCES jobs(id),
    status          VARCHAR(20) NOT NULL DEFAULT 'PENDING',  -- 'PENDING'|'COMPLETE'|'FAILED'
    questions       JSONB NOT NULL DEFAULT '[]'::jsonb,       -- [{question, category, tip}]
    error           TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at    TIMESTAMPTZ,

    CONSTRAINT chk_interview_prep_status CHECK (status IN ('PENDING', 'COMPLETE', 'FAILED'))
);

CREATE INDEX idx_interview_prep_user ON interview_prep (user_id, created_at DESC);
