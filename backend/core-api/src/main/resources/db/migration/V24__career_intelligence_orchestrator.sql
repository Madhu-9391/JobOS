-- Durable Career Intelligence Orchestrator state: plans, tasks, memory and observed outcomes.
CREATE TABLE career_agent_runs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    status VARCHAR(20) NOT NULL DEFAULT 'PLANNED',
    goal TEXT NOT NULL,
    summary TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    CONSTRAINT chk_career_agent_run_status CHECK (status IN ('PLANNED','ACTIVE','COMPLETED','PARTIAL','FAILED'))
);
CREATE INDEX idx_career_agent_runs_user ON career_agent_runs(user_id, created_at DESC);

CREATE TABLE career_agent_tasks (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    run_id UUID NOT NULL REFERENCES career_agent_runs(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    agent_type VARCHAR(40) NOT NULL,
    title VARCHAR(180) NOT NULL,
    rationale TEXT NOT NULL,
    recommended_action TEXT NOT NULL,
    priority VARCHAR(12) NOT NULL DEFAULT 'MEDIUM',
    status VARCHAR(20) NOT NULL DEFAULT 'READY',
    attempts INT NOT NULL DEFAULT 0,
    max_attempts INT NOT NULL DEFAULT 3,
    last_error TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    completed_at TIMESTAMPTZ,
    CONSTRAINT chk_career_task_priority CHECK (priority IN ('CRITICAL','HIGH','MEDIUM','LOW')),
    CONSTRAINT chk_career_task_status CHECK (status IN ('READY','RUNNING','BLOCKED','COMPLETED','FAILED','CANCELLED'))
);
CREATE INDEX idx_career_tasks_user_status ON career_agent_tasks(user_id, status, priority);
CREATE INDEX idx_career_tasks_run ON career_agent_tasks(run_id, created_at);

CREATE TABLE career_memory (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    memory_key VARCHAR(120) NOT NULL,
    category VARCHAR(40) NOT NULL,
    content TEXT NOT NULL,
    source VARCHAR(80) NOT NULL DEFAULT 'USER',
    confidence NUMERIC(4,3) NOT NULL DEFAULT 1.000,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE(user_id, memory_key)
);
CREATE INDEX idx_career_memory_user ON career_memory(user_id, category, updated_at DESC);

CREATE TABLE career_outcomes (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    task_id UUID REFERENCES career_agent_tasks(id) ON DELETE SET NULL,
    agent_type VARCHAR(40) NOT NULL,
    outcome VARCHAR(40) NOT NULL,
    notes TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_career_outcomes_user_agent ON career_outcomes(user_id, agent_type, created_at DESC);
ALTER TABLE career_agent_tasks ADD COLUMN result TEXT;
