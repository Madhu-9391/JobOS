-- Persist authenticated session ownership and workflow state. Live Chromium browser contexts,
-- screenshots and resume contents remain ephemeral and are deliberately not stored here.
CREATE TABLE application_copilot_sessions (
    session_id          VARCHAR(64) PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    job_id              UUID NOT NULL REFERENCES jobs(id) ON DELETE CASCADE,
    resume_id           UUID NOT NULL REFERENCES resumes(id) ON DELETE CASCADE,
    status              VARCHAR(40) NOT NULL,
    platform            VARCHAR(40),
    application_url     VARCHAR(2048),
    status_message      VARCHAR(1000),
    pages_visited       INTEGER,
    auto_submit_attempted BOOLEAN,
    auto_submit_enabled BOOLEAN NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at          TIMESTAMPTZ NOT NULL,
    completed_at        TIMESTAMPTZ,
    version             BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT chk_copilot_session_status CHECK (status IN (
        'STARTING', 'AWAITING_REVIEW', 'SUBMITTED', 'SUBMISSION_UNVERIFIED',
        'BLOCKED_CAPTCHA', 'BLOCKED_MFA', 'BLOCKED_USER_INPUT',
        'BLOCKED_REQUIRED_FIELDS', 'FAILED', 'DISCARDED', 'EXPIRED'
    ))
);

CREATE INDEX idx_copilot_sessions_user_created
    ON application_copilot_sessions (user_id, created_at DESC);
CREATE INDEX idx_copilot_sessions_active_expiry
    ON application_copilot_sessions (expires_at)
    WHERE status NOT IN ('SUBMITTED', 'FAILED', 'DISCARDED', 'EXPIRED');
