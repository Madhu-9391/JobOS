-- V4: Application tracking + its append-only event/audit log.

CREATE TABLE applications (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    job_id              UUID NOT NULL REFERENCES jobs(id),
    resume_id           UUID REFERENCES resumes(id),      -- which tailored resume version was used
    cover_letter_id     UUID,                              -- FK added once cover-letter module exists
    stage               VARCHAR(20) NOT NULL DEFAULT 'APPLIED',
    salary_offered      NUMERIC,
    notes               TEXT,
    applied_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_activity_at    TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT chk_applications_stage CHECK (stage IN (
        'APPLIED', 'OA', 'ASSIGNMENT', 'HR_ROUND', 'TECHNICAL',
        'MANAGER_ROUND', 'OFFER', 'REJECTED', 'GHOSTED'
    )),
    CONSTRAINT uq_applications_user_job UNIQUE (user_id, job_id)
);

CREATE INDEX idx_applications_user_stage ON applications (user_id, stage);
CREATE INDEX idx_applications_last_activity ON applications (last_activity_at);

CREATE TABLE application_events (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    application_id      UUID NOT NULL REFERENCES applications(id) ON DELETE CASCADE,
    event_type          VARCHAR(50) NOT NULL,   -- e.g. 'STAGE_CHANGED', 'NOTE_ADDED', 'FOLLOWUP_DRAFT_READY', 'FOLLOWUP_SENT'
    actor               VARCHAR(50) NOT NULL,   -- 'USER' | 'SYSTEM' | 'AGENT:<name>'
    payload             JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Append-only by convention (enforced at the application layer — every write is an INSERT,
-- never an UPDATE/DELETE), which is what makes this table a trustworthy audit trail.
CREATE INDEX idx_application_events_app_id ON application_events (application_id, created_at DESC);
