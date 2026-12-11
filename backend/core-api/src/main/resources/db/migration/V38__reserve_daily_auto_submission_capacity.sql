-- Reserve a per-user auto-submit slot under a row lock before starting browser automation.
-- This prevents concurrent Beast Mode messages from both passing the same daily-cap check.
ALTER TABLE user_automation_preferences
    ADD COLUMN IF NOT EXISTS auto_submission_reserved_on DATE,
    ADD COLUMN IF NOT EXISTS auto_submission_reservations INT NOT NULL DEFAULT 0;

ALTER TABLE user_automation_preferences
    ADD CONSTRAINT chk_auto_submission_reservations_nonnegative
        CHECK (auto_submission_reservations >= 0);
