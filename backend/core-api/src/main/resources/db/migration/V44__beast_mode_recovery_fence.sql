-- Existing in-flight work is ambiguous; do not replay it.
ALTER TABLE job_matches ADD COLUMN beast_mode_side_effect_started boolean NOT NULL DEFAULT true;
