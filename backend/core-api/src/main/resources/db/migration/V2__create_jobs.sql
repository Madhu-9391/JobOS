-- V2: Job listings + per-user computed match/score records.

CREATE TABLE jobs (
    id                          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    source                      VARCHAR(50) NOT NULL,   -- 'greenhouse' | 'lever' | 'ashby' | 'manual'
    source_job_id               VARCHAR(255) NOT NULL,
    title                       VARCHAR(500) NOT NULL,
    company                     VARCHAR(255) NOT NULL,
    location                    VARCHAR(255),
    remote_type                 VARCHAR(20),            -- 'REMOTE' | 'HYBRID' | 'ONSITE' | NULL (unknown)
    salary_min                  NUMERIC,
    salary_max                  NUMERIC,
    experience_years_min        INT,
    experience_years_max        INT,
    description                 TEXT NOT NULL,
    description_tsv             TSVECTOR GENERATED ALWAYS AS (to_tsvector('english', description)) STORED,
    requires_visa_sponsorship   BOOLEAN,
    apply_url                   VARCHAR(1000) NOT NULL,
    deadline                    DATE,
    company_rating              NUMERIC,
    raw_json                    JSONB NOT NULL DEFAULT '{}'::jsonb,
    scraped_at                  TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at                  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                  TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT uq_jobs_source_sourcejobid UNIQUE (source, source_job_id),
    CONSTRAINT chk_jobs_remote_type CHECK (remote_type IN ('REMOTE', 'HYBRID', 'ONSITE') OR remote_type IS NULL)
);

CREATE INDEX idx_jobs_description_tsv ON jobs USING GIN (description_tsv);
CREATE INDEX idx_jobs_company ON jobs (company);
CREATE INDEX idx_jobs_scraped_at ON jobs (scraped_at DESC);

CREATE TRIGGER trg_jobs_updated_at
    BEFORE UPDATE ON jobs
    FOR EACH ROW
    EXECUTE FUNCTION set_updated_at();

CREATE TABLE job_matches (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    job_id              UUID NOT NULL REFERENCES jobs(id) ON DELETE CASCADE,
    ats_score           INT NOT NULL,
    keyword_score       INT NOT NULL,       -- sub-score 0-60, see SAD §5 step 2
    semantic_score      INT NOT NULL,       -- sub-score 0-25, see SAD §5 step 3
    fit_score           INT NOT NULL,       -- sub-score 0-15, see SAD §5 step 4
    resume_match_pct    NUMERIC NOT NULL,
    matched_skills      TEXT[] NOT NULL DEFAULT '{}',
    missing_skills      TEXT[] NOT NULL DEFAULT '{}',
    priority            VARCHAR(10) NOT NULL,   -- 'GREEN' | 'YELLOW' | 'RED'
    status              VARCHAR(20) NOT NULL DEFAULT 'NEW', -- 'NEW' | 'BOOKMARKED' | 'HIDDEN' | 'APPLIED'
    computed_at         TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT uq_job_matches_user_job UNIQUE (user_id, job_id),
    CONSTRAINT chk_job_matches_priority CHECK (priority IN ('GREEN', 'YELLOW', 'RED')),
    CONSTRAINT chk_job_matches_status CHECK (status IN ('NEW', 'BOOKMARKED', 'HIDDEN', 'APPLIED'))
);

CREATE INDEX idx_job_matches_user_priority ON job_matches (user_id, priority, computed_at DESC);
CREATE INDEX idx_job_matches_user_status ON job_matches (user_id, status);
