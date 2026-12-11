-- V5: Contacts (manually added — no Hunter.io/Apollo/Clearbit, see SAD Module 3 notes) and
-- referral emails drafted from them, with open tracking via pixel.

CREATE TABLE contacts (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    company             VARCHAR(255) NOT NULL,
    name                VARCHAR(255) NOT NULL,
    role                VARCHAR(255),
    email               VARCHAR(255),
    linkedin_url        VARCHAR(500),
    source              VARCHAR(20) NOT NULL DEFAULT 'MANUAL',  -- 'MANUAL' | 'COMPANY_SITE' | 'USER_PROVIDED'
    confidence_score    NUMERIC NOT NULL DEFAULT 0.5,           -- 0-1, reflects how the contact was sourced
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT chk_contacts_source CHECK (source IN ('MANUAL', 'COMPANY_SITE', 'USER_PROVIDED'))
);

CREATE INDEX idx_contacts_user_company ON contacts (user_id, company);
-- Fuzzy company-name search (handles "Acme Inc." vs "Acme" typos) using pg_trgm from V0's extensions.
CREATE INDEX idx_contacts_company_trgm ON contacts USING gin (company gin_trgm_ops);

CREATE TABLE referral_emails (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    contact_id          UUID NOT NULL REFERENCES contacts(id) ON DELETE CASCADE,
    application_id      UUID REFERENCES applications(id),
    subject             VARCHAR(500) NOT NULL,
    body                TEXT NOT NULL,
    status              VARCHAR(20) NOT NULL DEFAULT 'DRAFT',  -- 'DRAFT'|'SENT'|'DELIVERED'|'OPENED'|'REPLIED'|'FAILED'
    tracking_pixel_id   UUID NOT NULL DEFAULT gen_random_uuid(),
    sent_at             TIMESTAMPTZ,
    opened_at           TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT chk_referral_emails_status CHECK (
        status IN ('DRAFT', 'SENT', 'DELIVERED', 'OPENED', 'REPLIED', 'FAILED')
    )
);

CREATE UNIQUE INDEX idx_referral_emails_pixel ON referral_emails (tracking_pixel_id);
CREATE INDEX idx_referral_emails_application ON referral_emails (application_id);
