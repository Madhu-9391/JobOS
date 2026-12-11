-- Only one active run per source at a time. This closes the race between concurrent
-- manual requests and the scheduled discovery worker.
WITH ranked AS (
    SELECT id,
           row_number() OVER (PARTITION BY source_id ORDER BY created_at DESC, id DESC) AS position
    FROM discovery_runs
    WHERE status IN ('REQUESTED', 'RUNNING', 'FETCHING')
)
UPDATE discovery_runs AS run
SET status = 'ABORTED',
    error = COALESCE(run.error, 'Superseded by a newer active run during migration'),
    finished_at = COALESCE(run.finished_at, now())
FROM ranked
WHERE run.id = ranked.id AND ranked.position > 1;

CREATE UNIQUE INDEX uq_discovery_runs_one_active_per_source
    ON discovery_runs (source_id)
    WHERE status IN ('REQUESTED', 'RUNNING', 'FETCHING');
