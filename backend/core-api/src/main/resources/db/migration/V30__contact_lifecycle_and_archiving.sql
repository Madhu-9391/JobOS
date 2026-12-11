-- Preserve referral history while allowing users to maintain their contact list.
ALTER TABLE contacts
    ADD COLUMN is_active BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN updated_at TIMESTAMPTZ NOT NULL DEFAULT now();

CREATE INDEX idx_contacts_user_active_created
    ON contacts (user_id, is_active, created_at DESC);
