ALTER TABLE user_automation_preferences ADD COLUMN IF NOT EXISTS auto_discover_contacts BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE user_automation_preferences ADD COLUMN IF NOT EXISTS company_domain_mappings TEXT NOT NULL DEFAULT '';

