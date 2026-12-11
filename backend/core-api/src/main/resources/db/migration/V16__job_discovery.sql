-- V16: job discovery.
--   1. jobs can belong to ONE user (jobs found through a user's own Apify sources, and jobs they paste in);
--      owner_user_id NULL keeps today's meaning: a public posting from a job-board API, visible to everyone.
--   2. the user's Apify token (encrypted), their discovery sources, and the history of runs.

-- ---- 1. per-user ownership -------------------------------------------------------------------
ALTER TABLE jobs ADD COLUMN owner_user_id UUID REFERENCES users (id);
-- company + title + location, normalised: spots the same posting arriving from two portals
ALTER TABLE jobs ADD COLUMN fingerprint VARCHAR(64);

-- (source, source_job_id) was globally unique, so two users discovering the same posting would collide.
-- It is now unique per owner; public jobs (no owner) stay unique across everyone.
ALTER TABLE jobs DROP CONSTRAINT uq_jobs_source_sourcejobid;
CREATE UNIQUE INDEX uq_jobs_public_source ON jobs (source, source_job_id) WHERE owner_user_id IS NULL;
CREATE UNIQUE INDEX uq_jobs_owned_source ON jobs (owner_user_id, source, source_job_id) WHERE owner_user_id IS NOT NULL;
CREATE INDEX idx_jobs_owner_scraped ON jobs (owner_user_id, scraped_at DESC) WHERE owner_user_id IS NOT NULL;
CREATE INDEX idx_jobs_fingerprint ON jobs (fingerprint) WHERE fingerprint IS NOT NULL;

-- ---- 2. Apify ---------------------------------------------------------------------------------
-- One token per user, encrypted exactly like AI provider keys (AES-GCM; additional authenticated data
-- "<userId>|APIFY"). Only the last four characters are ever kept in the clear.
CREATE TABLE apify_credentials (
    user_id          UUID PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    encrypted_token  BYTEA       NOT NULL,
    key_version      INT         NOT NULL DEFAULT 1,
    token_last4      VARCHAR(4)  NOT NULL,
    apify_username   VARCHAR(100),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE discovery_sources (
    id                UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id           UUID         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    label             VARCHAR(100) NOT NULL,
    portal            VARCHAR(20)  NOT NULL,
    actor_id          VARCHAR(200) NOT NULL,
    input_json        JSONB        NOT NULL DEFAULT '{}'::jsonb,
    field_mapping     JSONB,
    max_items         INT          NOT NULL DEFAULT 50,
    interval_minutes  INT          NOT NULL DEFAULT 1440,
    enabled           BOOLEAN      NOT NULL DEFAULT FALSE,
    acknowledged_at   TIMESTAMPTZ,
    previewed_at      TIMESTAMPTZ,
    last_run_at       TIMESTAMPTZ,
    last_run_status   VARCHAR(20),
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT uq_discovery_sources_user_label UNIQUE (user_id, label),
    CONSTRAINT chk_discovery_sources_portal CHECK (portal IN ('LINKEDIN', 'NAUKRI', 'WELLFOUND', 'INSTAHYRE', 'OTHER')),
    CONSTRAINT chk_discovery_sources_limits CHECK (max_items BETWEEN 1 AND 200 AND interval_minutes >= 60)
);
CREATE INDEX idx_discovery_sources_user ON discovery_sources (user_id);

CREATE TABLE discovery_runs (
    id              UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    source_id       UUID        NOT NULL REFERENCES discovery_sources (id) ON DELETE CASCADE,
    user_id         UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    status          VARCHAR(20) NOT NULL,
    preview         BOOLEAN     NOT NULL DEFAULT FALSE,
    apify_run_id    VARCHAR(64),
    dataset_id      VARCHAR(64),
    items_fetched   INT         NOT NULL DEFAULT 0,
    items_skipped   INT         NOT NULL DEFAULT 0,
    jobs_created    INT         NOT NULL DEFAULT 0,
    jobs_duplicate  INT         NOT NULL DEFAULT 0,
    error           VARCHAR(500),
    cost_usd        NUMERIC(10, 4),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    started_at      TIMESTAMPTZ,
    finished_at     TIMESTAMPTZ,

    CONSTRAINT chk_discovery_runs_status CHECK (status IN
        ('REQUESTED', 'RUNNING', 'FETCHING', 'SUCCEEDED', 'FAILED', 'TIMED_OUT', 'ABORTED'))
);
CREATE INDEX idx_discovery_runs_source ON discovery_runs (source_id, created_at DESC);
CREATE INDEX idx_discovery_runs_active ON discovery_runs (status) WHERE status IN ('REQUESTED', 'RUNNING', 'FETCHING');
