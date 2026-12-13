-- Immutable JSON snapshots and their owner-scoped lookup indexes. Mutable kinds
-- (draft, conversation and task) are updated under a learner or row lock.
CREATE TABLE workspace_record (
    record_id VARCHAR(64) PRIMARY KEY,
    owner_id VARCHAR(64) NOT NULL REFERENCES learner_session(learner_id),
    kind VARCHAR(32) NOT NULL,
    group_id VARCHAR(128),
    category VARCHAR(40),
    sort_at TIMESTAMP WITH TIME ZONE NOT NULL,
    payload TEXT NOT NULL
);
CREATE INDEX workspace_history ON workspace_record(owner_id,kind,sort_at DESC,record_id DESC);
CREATE INDEX workspace_group ON workspace_record(owner_id,kind,group_id,sort_at DESC,record_id DESC);
CREATE TABLE workspace_request (
    owner_id VARCHAR(64) NOT NULL REFERENCES learner_session(learner_id),
    route VARCHAR(200) NOT NULL,
    request_key VARCHAR(64) NOT NULL,
    digest VARCHAR(64) NOT NULL,
    response_json TEXT NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY(owner_id,route,request_key)
);
CREATE INDEX workspace_expiry ON workspace_request(expires_at);
CREATE TABLE published_problem (
    problem_id VARCHAR(64) NOT NULL,
    problem_version BIGINT NOT NULL CHECK (problem_version > 0),
    test_version BIGINT NOT NULL CHECK (test_version > 0),
    definition_json TEXT NOT NULL,
    metadata_json TEXT NOT NULL,
    suite_json TEXT NOT NULL,
    reference_json TEXT NOT NULL,
    PRIMARY KEY(problem_id,problem_version)
);
