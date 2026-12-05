CREATE TABLE exercise_version (
    exercise_id VARCHAR(64) NOT NULL REFERENCES exercise (exercise_id),
    exercise_version BIGINT NOT NULL CHECK (exercise_version >= 1),
    source_draft_revision BIGINT NOT NULL CHECK (source_draft_revision >= 1),
    definition_json TEXT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (exercise_id, exercise_version)
);

CREATE TABLE personal_test_version (
    exercise_id VARCHAR(64) NOT NULL,
    test_version BIGINT NOT NULL CHECK (test_version >= 1),
    exercise_version BIGINT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (exercise_id, test_version),
    FOREIGN KEY (exercise_id, exercise_version)
        REFERENCES exercise_version (exercise_id, exercise_version)
);

CREATE TABLE test_case (
    exercise_id VARCHAR(64) NOT NULL,
    test_version BIGINT NOT NULL,
    case_id VARCHAR(64) NOT NULL,
    position_index INTEGER NOT NULL CHECK (position_index >= 0),
    case_json TEXT NOT NULL,
    PRIMARY KEY (exercise_id, test_version, case_id),
    UNIQUE (exercise_id, test_version, position_index),
    FOREIGN KEY (exercise_id, test_version)
        REFERENCES personal_test_version (exercise_id, test_version)
);

-- Confirmation keys are scoped to owner + the concrete exercise /confirm path.
-- This record commits with both immutable snapshots and the resource pointers.
CREATE TABLE exercise_confirmation_requests (
    exercise_id VARCHAR(64) NOT NULL REFERENCES exercise (exercise_id),
    owner_learner_id VARCHAR(64) NOT NULL REFERENCES learner_session (learner_id),
    idempotency_key VARCHAR(64) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_json TEXT NOT NULL,
    http_status INTEGER NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (owner_learner_id, exercise_id, idempotency_key)
);

CREATE INDEX idx_confirmation_request_expiry ON exercise_confirmation_requests (expires_at);
