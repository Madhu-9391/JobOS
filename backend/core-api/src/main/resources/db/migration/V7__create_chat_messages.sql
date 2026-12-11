-- V7: Career Coach conversation history. Kept simple (no separate "conversation" grouping)
-- since this is a single ongoing coach thread per user, not a multi-thread chat product.

CREATE TABLE chat_messages (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id     UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    role        VARCHAR(10) NOT NULL,   -- 'USER' | 'ASSISTANT'
    content     TEXT NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT chk_chat_messages_role CHECK (role IN ('USER', 'ASSISTANT'))
);

CREATE INDEX idx_chat_messages_user ON chat_messages (user_id, created_at);
