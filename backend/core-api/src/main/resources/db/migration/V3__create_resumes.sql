-- V3: Resumes (master + tailored). Embedding column enables semantic similarity scoring
-- (SAD §5 step 3) without a separate vector database.

CREATE TABLE resumes (
    id                  UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id             UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    type                VARCHAR(20) NOT NULL,       -- 'MASTER' | 'TAILORED'
    job_id              UUID REFERENCES jobs(id),   -- set only for TAILORED resumes
    version             INT NOT NULL DEFAULT 1,
    parent_resume_id    UUID REFERENCES resumes(id),

    raw_text            TEXT NOT NULL,               -- plain-text resume content (source of truth for scoring)
    latex_source        TEXT,
    pdf_object_key       VARCHAR(500),
    docx_object_key      VARCHAR(500),

    extracted_json      JSONB NOT NULL DEFAULT '{}'::jsonb,  -- skills/projects/experience/education, see Module 1
    embedding           vector(768),                 -- nomic-embed-text produces 768-dim vectors

    ats_score           INT,
    is_active           BOOLEAN NOT NULL DEFAULT true,  -- false = rolled back / superseded

    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),

    CONSTRAINT chk_resumes_type CHECK (type IN ('MASTER', 'TAILORED'))
);

CREATE INDEX idx_resumes_user_type ON resumes (user_id, type, is_active);
CREATE INDEX idx_resumes_job ON resumes (job_id) WHERE job_id IS NOT NULL;
-- IVFFlat index for fast approximate nearest-neighbor search once there's enough data;
-- harmless (just unused) at low row counts.
CREATE INDEX idx_resumes_embedding ON resumes USING ivfflat (embedding vector_cosine_ops) WITH (lists = 100);
