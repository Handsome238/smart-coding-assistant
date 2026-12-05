CREATE TABLE learner_session (
    session_id VARCHAR(64) PRIMARY KEY,
    learner_id VARCHAR(64) NOT NULL UNIQUE,
    display_name VARCHAR(96) NOT NULL,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    revoked BOOLEAN NOT NULL DEFAULT FALSE
);

CREATE INDEX idx_learner_session_expiry ON learner_session (expires_at);

-- Separate table scopes these keys to POST /api/sessions; session creation and replay are one transaction.
CREATE TABLE session_creation_requests (
    client_id VARCHAR(64) NOT NULL,
    idempotency_key VARCHAR(64) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_json TEXT NOT NULL,
    http_status INTEGER NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (client_id, idempotency_key)
);

CREATE INDEX idx_session_creation_expiry ON session_creation_requests (expires_at);
