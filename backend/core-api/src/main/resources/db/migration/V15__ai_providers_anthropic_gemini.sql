-- V15: widen the provider list to include Anthropic (Claude) and Google (Gemini), and drop
-- user_ai_routing.fallback_provider_id.
--
-- Fallback is no longer one configured "secondary" provider per task. For each task the hub
-- builds an ordered chain, best model first, from whichever providers the user has actually
-- added, and walks down it on failure - so a single fallback column would be dead schema.
-- (V14 is left untouched on purpose: a migration that may already have been applied must
-- never be edited.)

ALTER TABLE user_ai_providers DROP CONSTRAINT chk_user_ai_providers_type;
ALTER TABLE user_ai_providers ADD CONSTRAINT chk_user_ai_providers_type CHECK (
    provider_type IN ('OPENAI', 'ANTHROPIC', 'GEMINI', 'GROQ', 'DEEPSEEK', 'TOGETHER', 'OPENROUTER')
);

ALTER TABLE user_ai_routing DROP COLUMN fallback_provider_id;
