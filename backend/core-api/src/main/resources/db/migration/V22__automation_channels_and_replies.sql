ALTER TABLE contacts DROP CONSTRAINT IF EXISTS chk_contacts_source;
ALTER TABLE contacts ADD CONSTRAINT chk_contacts_source
  CHECK (source IN ('MANUAL', 'COMPANY_SITE', 'USER_PROVIDED', 'HUNTER'));
ALTER TABLE contacts ADD COLUMN IF NOT EXISTS email_verified BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE contacts ADD COLUMN IF NOT EXISTS source_url VARCHAR(1000);
CREATE UNIQUE INDEX IF NOT EXISTS uq_contacts_user_email ON contacts(user_id, lower(email)) WHERE email IS NOT NULL;

ALTER TABLE applications ADD COLUMN IF NOT EXISTS followup_email VARCHAR(320);

CREATE TABLE IF NOT EXISTS user_automation_preferences (
  user_id UUID PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  auto_send_referrals BOOLEAN NOT NULL DEFAULT FALSE,
  auto_send_followups BOOLEAN NOT NULL DEFAULT FALSE,
  auto_submit_applications BOOLEAN NOT NULL DEFAULT FALSE,
  allowed_auto_submit_domains TEXT NOT NULL DEFAULT '',
  max_auto_submissions_per_day INTEGER NOT NULL DEFAULT 5 CHECK (max_auto_submissions_per_day BETWEEN 1 AND 25),
  updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS outbound_emails (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  application_id UUID REFERENCES applications(id) ON DELETE SET NULL,
  referral_email_id UUID REFERENCES referral_emails(id) ON DELETE SET NULL,
  email_type VARCHAR(30) NOT NULL,
  to_email VARCHAR(320) NOT NULL,
  subject VARCHAR(500) NOT NULL,
  message_id VARCHAR(998),
  sent_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_outbound_email_message ON outbound_emails(message_id);
CREATE INDEX IF NOT EXISTS idx_outbound_email_recipient_subject ON outbound_emails(lower(to_email), lower(subject));

CREATE TABLE IF NOT EXISTS recruiter_replies (
  id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
  user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  outbound_email_id UUID REFERENCES outbound_emails(id) ON DELETE SET NULL,
  application_id UUID REFERENCES applications(id) ON DELETE SET NULL,
  referral_email_id UUID REFERENCES referral_emails(id) ON DELETE SET NULL,
  external_message_id VARCHAR(998) NOT NULL,
  from_email VARCHAR(320) NOT NULL,
  subject VARCHAR(500),
  body TEXT,
  received_at TIMESTAMPTZ NOT NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
  CONSTRAINT uq_recruiter_replies_external_message UNIQUE(external_message_id)
);
CREATE INDEX IF NOT EXISTS idx_recruiter_replies_user_received ON recruiter_replies(user_id, received_at DESC);
