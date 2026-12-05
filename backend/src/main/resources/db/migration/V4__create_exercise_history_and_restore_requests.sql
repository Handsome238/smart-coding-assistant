-- A history entry must reference a real definition/test pair, including its restore source.
ALTER TABLE personal_test_version ADD CONSTRAINT uq_personal_test_version_pair
    UNIQUE (exercise_id, exercise_version, test_version);

CREATE TABLE exercise_history (
    history_id VARCHAR(64) PRIMARY KEY,
    exercise_id VARCHAR(64) NOT NULL REFERENCES exercise (exercise_id),
    event_type VARCHAR(32) NOT NULL,
    exercise_version BIGINT NOT NULL,
    test_version BIGINT NOT NULL,
    restored_from_exercise_version BIGINT,
    restored_from_test_version BIGINT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    UNIQUE (exercise_id, test_version),
    FOREIGN KEY (exercise_id, exercise_version, test_version)
        REFERENCES personal_test_version (exercise_id, exercise_version, test_version),
    FOREIGN KEY (exercise_id, restored_from_exercise_version, restored_from_test_version)
        REFERENCES personal_test_version (exercise_id, exercise_version, test_version),
    CONSTRAINT chk_exercise_history_type CHECK
        (event_type IN ('CONFIRMED', 'DEFINITION_UPDATED', 'TESTS_UPDATED', 'RESTORED')),
    CONSTRAINT chk_exercise_history_restore CHECK (
        (event_type = 'RESTORED' AND restored_from_exercise_version IS NOT NULL
            AND restored_from_test_version IS NOT NULL)
        OR (event_type <> 'RESTORED' AND restored_from_exercise_version IS NULL
            AND restored_from_test_version IS NULL))
);

CREATE INDEX idx_exercise_history_page ON exercise_history
    (exercise_id, created_at DESC, history_id DESC);

-- V3 confirmations already produced immutable pairs. Retain their original times.
-- The row number is global, deterministic and short enough for the public ID contract.
INSERT INTO exercise_history
    (history_id, exercise_id, event_type, exercise_version, test_version, created_at)
SELECT CONCAT('eh-migrated-', CAST(ROW_NUMBER() OVER (ORDER BY exercise_id, test_version) AS VARCHAR)),
       exercise_id, CASE WHEN exercise_version = 1 THEN 'CONFIRMED' ELSE 'DEFINITION_UPDATED' END,
       exercise_version, test_version, created_at
FROM personal_test_version;

-- Restore keys have their own concrete POST path scope, separate from confirmation.
CREATE TABLE exercise_restore_requests (
    exercise_id VARCHAR(64) NOT NULL REFERENCES exercise (exercise_id),
    owner_learner_id VARCHAR(64) NOT NULL REFERENCES learner_session (learner_id),
    idempotency_key VARCHAR(64) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    response_json TEXT NOT NULL,
    http_status INTEGER NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (owner_learner_id, exercise_id, idempotency_key)
);

CREATE INDEX idx_restore_request_expiry ON exercise_restore_requests (expires_at);
