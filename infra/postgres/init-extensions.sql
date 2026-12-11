-- Runs once, on first container start, against the jobos database.
-- pgvector: lets us store resume/JD embeddings for semantic ATS scoring (§5 of the SAD)
--           and RAG for the Career Coach — no separate vector DB needed.
-- pg_trgm : fuzzy text search (company name matching, contact dedupe).
-- uuid-ossp: gen_random_uuid() alternative on older builds (pgcrypto covers gen_random_uuid()).

CREATE EXTENSION IF NOT EXISTS vector;
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE EXTENSION IF NOT EXISTS pgcrypto;
