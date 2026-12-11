-- V9: Persisted notifications, pushed in realtime over WebSocket when the user is connected
-- and always available here for whenever they next check (Module 7).

CREATE TABLE notifications (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    type        VARCHAR(50) NOT NULL,   -- 'NEW_JOB_MATCH' | 'RESUME_READY' | 'COVER_LETTER_READY' |
                                         -- 'REFERRAL_OPENED' | 'FOLLOWUP_DRAFT_READY' | 'BEAST_MODE_COMPLETE'
    title       VARCHAR(255) NOT NULL,
    body        TEXT,
    link_path   VARCHAR(500),           -- frontend route to navigate to on click, e.g. "/jobs"
    is_read     BOOLEAN NOT NULL DEFAULT false,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_notifications_user_unread ON notifications (user_id, is_read, created_at DESC);
