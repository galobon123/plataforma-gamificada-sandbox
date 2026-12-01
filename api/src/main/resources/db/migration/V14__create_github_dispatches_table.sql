CREATE TABLE github_dispatches (
    job_id VARCHAR(255) PRIMARY KEY,
    workflow_run_id VARCHAR(255),
    dispatched_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL
);
