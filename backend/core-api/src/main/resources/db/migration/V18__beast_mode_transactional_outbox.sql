-- Transactional outbox: a Beast Mode candidate claim and its message are persisted atomically.
CREATE TABLE beast_mode_outbox (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    event_type VARCHAR(80) NOT NULL,
    payload TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    attempts INT NOT NULL DEFAULT 0,
    last_error VARCHAR(500)
);

CREATE INDEX idx_beast_mode_outbox_pending
    ON beast_mode_outbox (next_attempt_at, created_at)
    WHERE published_at IS NULL;
