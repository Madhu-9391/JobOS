-- Distinguish human-owned RUNNING tasks from AI worker executions.
-- A token prevents an expired worker from overwriting the result of a later retry.
ALTER TABLE career_agent_tasks
    ADD COLUMN execution_token UUID;

CREATE INDEX idx_career_tasks_execution_lease
    ON career_agent_tasks(updated_at)
    WHERE status = 'RUNNING' AND execution_token IS NOT NULL;
