-- An explicitly paired device owns its commands and local session routes. Credentials are
-- random 256-bit tokens; only their SHA-256 digests are stored. Transient command bodies
-- and results are encrypted, cleared on delivery/consumption and expired by the janitor.
CREATE TABLE browser_agent_devices (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    label VARCHAR(80) NOT NULL,
    token_digest VARCHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_seen_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    UNIQUE (id, user_id)
);
CREATE UNIQUE INDEX uq_browser_agent_active_user ON browser_agent_devices(user_id) WHERE revoked_at IS NULL;

CREATE TABLE browser_agent_commands (
    id UUID PRIMARY KEY,
    device_id UUID NOT NULL REFERENCES browser_agent_devices(id) ON DELETE CASCADE,
    method VARCHAR(4) NOT NULL CHECK (method IN ('GET','POST')),
    path VARCHAR(120) NOT NULL,
    state VARCHAR(12) NOT NULL CHECK (state IN ('QUEUED','DELIVERED','COMPLETED','EXPIRED')),
    payload BYTEA,
    result BYTEA,
    key_version INT NOT NULL,
    http_status INT CHECK (http_status BETWEEN 200 AND 599),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    delivered_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ
);
CREATE UNIQUE INDEX uq_browser_agent_pending_device ON browser_agent_commands(device_id)
    WHERE state IN ('QUEUED','DELIVERED');
CREATE INDEX idx_browser_agent_expiry ON browser_agent_commands(expires_at);

-- Never send a session created on a desktop to the cloud worker after a restart or revocation.
CREATE TABLE browser_agent_session_routes (
    session_id VARCHAR(64) PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    device_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    FOREIGN KEY(device_id, user_id) REFERENCES browser_agent_devices(id, user_id) ON DELETE CASCADE
);
CREATE INDEX idx_browser_agent_routes_created ON browser_agent_session_routes(created_at);
