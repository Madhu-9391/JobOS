CREATE TABLE company_watches (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    company varchar(160) NOT NULL,
    career_url varchar(1000) NOT NULL,
    board_url varchar(1000),
    provider varchar(20) CHECK (provider IN ('greenhouse','lever','ashby')),
    board_key varchar(100),
    interval_minutes integer NOT NULL CHECK (interval_minutes BETWEEN 60 AND 10080),
    enabled boolean NOT NULL DEFAULT true,
    next_sync_at timestamptz NOT NULL DEFAULT now(),
    claimed_at timestamptz,
    last_attempt_at timestamptz,
    last_verified_at timestamptz,
    last_error varchar(250),
    CONSTRAINT unique_company_watch_url UNIQUE (user_id,career_url),
    CONSTRAINT matching_company_board_fields CHECK ((provider IS NULL) = (board_key IS NULL))
);
CREATE INDEX company_watch_due ON company_watches(next_sync_at) WHERE enabled AND provider IS NOT NULL;
CREATE UNIQUE INDEX company_watch_board_per_user ON company_watches(user_id,provider,board_key)
    WHERE provider IS NOT NULL;

ALTER TABLE jobs ADD COLUMN company_watch_id uuid REFERENCES company_watches(id) ON DELETE SET NULL;
ALTER TABLE jobs ADD COLUMN last_verified_at timestamptz;
ALTER TABLE jobs ADD COLUMN closed_at timestamptz;
CREATE INDEX jobs_company_watch ON jobs(company_watch_id) WHERE company_watch_id IS NOT NULL;
