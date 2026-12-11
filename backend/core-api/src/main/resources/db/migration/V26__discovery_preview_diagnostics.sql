ALTER TABLE discovery_runs
    ADD COLUMN items_valid INT NOT NULL DEFAULT 0,
    ADD COLUMN skip_reasons JSONB NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN duplicate_reasons JSONB NOT NULL DEFAULT '{}'::jsonb,
    ADD COLUMN field_mapping_suggestions JSONB,
    ADD COLUMN preview_items JSONB;
