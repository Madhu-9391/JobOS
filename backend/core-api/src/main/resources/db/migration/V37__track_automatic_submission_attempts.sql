-- A browser/worker can crash after the employer portal accepts a submission but before
-- JobOS receives the confirmation. Persist the attempt before starting the external side
-- effect so a redelivery routes uncertain outcomes to manual verification rather than
-- blindly submitting a duplicate application.
ALTER TABLE applications
    ADD COLUMN IF NOT EXISTS auto_submission_attempted_at TIMESTAMPTZ;
