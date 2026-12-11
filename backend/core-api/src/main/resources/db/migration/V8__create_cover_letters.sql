-- V8: Cover letters, generated asynchronously by the cover-letter agent (Module 13).

CREATE TABLE cover_letters (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    job_id              UUID NOT NULL REFERENCES jobs(id),
    application_id      UUID REFERENCES applications(id),
    status              VARCHAR(20) NOT NULL DEFAULT 'PENDING',  -- 'PENDING'|'COMPLETE'|'FAILED'
    content             TEXT,
    pdf_object_key      VARCHAR(500),
    error               TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at        TIMESTAMPTZ,

    CONSTRAINT chk_cover_letters_status CHECK (status IN ('PENDING', 'COMPLETE', 'FAILED'))
);

CREATE INDEX idx_cover_letters_user ON cover_letters (user_id, created_at DESC);

-- applications.cover_letter_id was left as a plain UUID column (no FK) back in V4 since this
-- table didn't exist yet. Add the real foreign key now that it does.
ALTER TABLE applications
    ADD CONSTRAINT fk_applications_cover_letter
    FOREIGN KEY (cover_letter_id) REFERENCES cover_letters(id);
