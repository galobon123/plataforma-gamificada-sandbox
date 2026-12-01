-- SQL work is independent of academic close events and of Git grading jobs.
CREATE TABLE sql_operation_capacity (capacity_key INTEGER PRIMARY KEY CHECK (capacity_key = 1));
INSERT INTO sql_operation_capacity (capacity_key) VALUES (1);

CREATE TABLE sql_operation (
    id UUID PRIMARY KEY,
    owner_id VARCHAR(200) NOT NULL,
    context_id VARCHAR(200) NOT NULL,
    purpose VARCHAR(16) NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    request_json TEXT NOT NULL,
    runner_image VARCHAR(512) NOT NULL,
    state VARCHAR(16) NOT NULL CHECK (state IN ('QUEUED', 'RUNNING', 'COMPLETED', 'FAILED', 'CANCELLED')),
    lease_id UUID,
    lease_expires_at TIMESTAMP WITH TIME ZONE,
    attempts INTEGER NOT NULL DEFAULT 0,
    result_json TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_sql_operation_queue ON sql_operation (state, created_at);
CREATE INDEX idx_sql_operation_lease ON sql_operation (state, lease_expires_at);
CREATE INDEX idx_sql_operation_context ON sql_operation (owner_id, context_id, purpose, state);

CREATE TABLE sql_worker_heartbeat (
    worker_id UUID PRIMARY KEY,
    runner_image VARCHAR(512) NOT NULL,
    seen_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_sql_worker_capability ON sql_worker_heartbeat (runner_image, seen_at);

-- No role grants: the SQL worker is the API artifact with app.sql.worker-enabled=true and
-- shares the API datasource. sandbox_worker was retired by V16 (NOLOGIN, no schema usage).
