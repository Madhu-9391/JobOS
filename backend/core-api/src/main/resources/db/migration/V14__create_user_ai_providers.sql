-- V14: User-owned AI providers (Phase 2b). Users bring their own API keys; JobOS never spends
-- the operator's quota. Keys are stored ONLY as AES-GCM ciphertext (see SecretCipher) - there is
-- deliberately no plaintext column anywhere.

-- Master switch for sending anything to a third-party AI provider. Off by default: a new
-- user's AI work stays on the local model until they explicitly opt in.
ALTER TABLE users ADD COLUMN ai_cloud_enabled BOOLEAN NOT NULL DEFAULT false;

CREATE TABLE user_ai_providers (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    provider_type       VARCHAR(30) NOT NULL,
    encrypted_api_key   BYTEA NOT NULL,                 -- nonce(12) || ciphertext || GCM tag
    key_version         INT NOT NULL DEFAULT 1,         -- which master key encrypted it (rotation)
    key_last4           VARCHAR(4) NOT NULL,            -- the only part of a key ever shown again
    default_model       VARCHAR(100),
    enabled             BOOLEAN NOT NULL DEFAULT true,
    cloud_consent_at    TIMESTAMPTZ NOT NULL,           -- explicit consent to send data to this provider
    last_test_status    VARCHAR(10),
    last_tested_at      TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT chk_user_ai_providers_type CHECK (
        provider_type IN ('OPENAI', 'GROQ', 'DEEPSEEK', 'TOGETHER', 'OPENROUTER')
    ),
    CONSTRAINT chk_user_ai_providers_test_status CHECK (
        last_test_status IS NULL OR last_test_status IN ('OK', 'FAILED')
    ),
    CONSTRAINT uq_user_ai_providers_user_type UNIQUE (user_id, provider_type)
);

CREATE INDEX idx_user_ai_providers_user ON user_ai_providers (user_id);

-- Per-user, per-task provider choice. A NULL provider means "use the local default".
-- EMBEDDING is deliberately absent from the CHECK: embeddings are pinned to the default
-- provider (stored vectors are a fixed vector(768) column), so the database itself refuses to
-- store a routing row for it.
CREATE TABLE user_ai_routing (
    id                      UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id                 UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    task                    VARCHAR(40) NOT NULL,
    provider_id             UUID REFERENCES user_ai_providers(id) ON DELETE SET NULL,
    fallback_provider_id    UUID REFERENCES user_ai_providers(id) ON DELETE SET NULL,
    updated_at              TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT chk_user_ai_routing_task CHECK (task IN (
        'RESUME_TAILORING', 'RESUME_EXTRACTION', 'COVER_LETTER', 'INTERVIEW_PREP',
        'CAREER_COACH', 'ATS_KEYWORD_EXTRACTION', 'FOLLOWUP_DRAFT', 'REFERRAL_DRAFT'
    )),
    CONSTRAINT uq_user_ai_routing_user_task UNIQUE (user_id, task)
);

CREATE INDEX idx_user_ai_routing_user ON user_ai_routing (user_id);
