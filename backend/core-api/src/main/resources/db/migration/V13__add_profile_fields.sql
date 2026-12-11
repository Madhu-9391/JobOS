-- V13: Profile fields the Application Copilot's automation service has expected since Module
-- 10 (see automation/src/types.ts's ResumeContext) but that never actually existed anywhere
-- in the data model - phone/LinkedIn/GitHub/portfolio autofill and work-authorization/notice-
-- period answers were silently always blank on every Copilot session as a result.

ALTER TABLE users
    ADD COLUMN phone VARCHAR(50),
    ADD COLUMN linkedin_url VARCHAR(500),
    ADD COLUMN github_url VARCHAR(500),
    ADD COLUMN portfolio_url VARCHAR(500),
    ADD COLUMN work_authorization VARCHAR(255),
    ADD COLUMN notice_period_days INT;
