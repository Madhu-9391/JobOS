-- Additive: preserve all existing provider preferences and migration checksums.
ALTER TABLE user_ai_routing ADD COLUMN model_id VARCHAR(100);
ALTER TABLE user_ai_routing DROP CONSTRAINT chk_user_ai_routing_task;
ALTER TABLE user_ai_routing ADD CONSTRAINT chk_user_ai_routing_task CHECK (task IN (
    'RESUME_TAILORING', 'RESUME_EXTRACTION', 'COVER_LETTER', 'INTERVIEW_PREP',
    'CAREER_COACH', 'CAREER_ORCHESTRATION', 'ATS_KEYWORD_EXTRACTION', 'FOLLOWUP_DRAFT', 'REFERRAL_DRAFT'
));
