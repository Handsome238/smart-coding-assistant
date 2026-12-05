CREATE TABLE exercise (
    exercise_id VARCHAR(64) PRIMARY KEY,
    owner_learner_id VARCHAR(64) NOT NULL REFERENCES learner_session (learner_id),
    title VARCHAR(400) NOT NULL,
    language VARCHAR(16) NOT NULL,
    entry_mode VARCHAR(32) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    current_exercise_version BIGINT,
    current_test_version BIGINT,
    practice_status VARCHAR(32) NOT NULL DEFAULT 'NOT_STARTED',
    last_practiced_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT chk_exercise_versions CHECK (
        (current_exercise_version IS NULL AND current_test_version IS NULL)
        OR (current_exercise_version IS NOT NULL AND current_test_version IS NOT NULL
            AND current_exercise_version >= 1 AND current_test_version >= 1)),
    CONSTRAINT chk_exercise_status CHECK (status IN ('DRAFT', 'CONFIRMED'))
);

CREATE INDEX idx_exercise_owner_list ON exercise
    (owner_learner_id, last_practiced_at DESC, updated_at DESC, exercise_id DESC);

CREATE TABLE exercise_draft (
    exercise_id VARCHAR(64) PRIMARY KEY REFERENCES exercise (exercise_id),
    draft_revision BIGINT NOT NULL CHECK (draft_revision >= 1),
    title VARCHAR(400) NOT NULL,
    raw_statement TEXT NOT NULL,
    definition_json TEXT,
    extraction_id VARCHAR(64),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

-- This table scopes idempotency to POST /api/exercises. Its insertion and resource
-- creation share a transaction; replay never reads a subsequently edited draft.
CREATE TABLE exercise_creation_requests (
    owner_learner_id VARCHAR(64) NOT NULL REFERENCES learner_session (learner_id),
    idempotency_key VARCHAR(64) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_json TEXT NOT NULL,
    http_status INTEGER NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (owner_learner_id, idempotency_key)
);

CREATE INDEX idx_exercise_creation_expiry ON exercise_creation_requests (expires_at);
