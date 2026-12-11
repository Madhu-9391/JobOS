-- Bound retries for the transactional outbox. A permanently undeliverable event must not
-- retain its job claim forever; the publisher releases that job for a later user-triggered run.
ALTER TABLE beast_mode_outbox
    ADD COLUMN dead_lettered_at TIMESTAMPTZ;

CREATE INDEX idx_beast_mode_outbox_dead_lettered
    ON beast_mode_outbox (dead_lettered_at)
    WHERE dead_lettered_at IS NOT NULL;
