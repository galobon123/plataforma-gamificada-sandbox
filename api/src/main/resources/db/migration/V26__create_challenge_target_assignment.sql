-- HU-10.3-T1: Challenge target assignment per (tests_repo, tests_path).
-- Real-submission lock checks reuse idx_grading_job_challenge from V24.

CREATE TABLE challenge_target_assignment (
    tests_repo          VARCHAR(200) NOT NULL,
    tests_path          VARCHAR(500) NOT NULL,
    pipeline_target_id  BIGINT       NOT NULL REFERENCES pipeline_target(id) ON DELETE RESTRICT,
    assigned_by         VARCHAR(100),
    assigned_at         TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tests_repo, tests_path)
);

CREATE INDEX idx_challenge_target_assignment_target
    ON challenge_target_assignment (pipeline_target_id);
