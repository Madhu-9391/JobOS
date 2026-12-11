ALTER TABLE job_matches
    ADD COLUMN contextual_score INT,
    ADD COLUMN contextual_rationale TEXT;

ALTER TABLE job_matches
    ADD CONSTRAINT chk_job_matches_contextual_score
        CHECK (contextual_score BETWEEN 0 AND 60 OR contextual_score IS NULL);

COMMENT ON COLUMN job_matches.keyword_score IS
    'Diagnostic keyword-overlap score (0-60); it is not the primary ATS score component.';
COMMENT ON COLUMN job_matches.contextual_score IS
    'Evidence-based contextual resume-to-role fit component of the ATS score (0-60).';
