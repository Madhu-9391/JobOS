-- Distinguish a user's manually in-progress task from a specialist-agent execution.
-- Older START actions wrote RUNNING with no execution token, so they were never
-- eligible for the execution-lease recovery job and could remain RUNNING forever.
ALTER TABLE career_agent_tasks
    DROP CONSTRAINT chk_career_task_status;

UPDATE career_agent_tasks
SET status = 'IN_PROGRESS'
WHERE status = 'RUNNING' AND execution_token IS NULL;

ALTER TABLE career_agent_tasks
    ADD CONSTRAINT chk_career_task_status
    CHECK (status IN ('READY','RUNNING','IN_PROGRESS','BLOCKED','COMPLETED','FAILED','CANCELLED'));
