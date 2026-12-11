-- Track confirmed portal submissions separately from prepared application packets.
ALTER TABLE beast_mode_runs
    ADD COLUMN applications_submitted INT NOT NULL DEFAULT 0;

ALTER TABLE beast_mode_runs
    ADD CONSTRAINT chk_beast_mode_runs_applications_submitted_nonnegative
        CHECK (applications_submitted >= 0);
