-- Scope idempotency, source-pair uniqueness and assignments to an organization.
ALTER TABLE executions DROP CONSTRAINT executions_idempotency_key_key;
CREATE UNIQUE INDEX uq_executions_organization_idempotency_key
    ON executions (organization_id, idempotency_key);

DROP INDEX uq_grading_job_source_pair;
DROP INDEX uq_grading_job_source_pair_ref;
CREATE UNIQUE INDEX uq_grading_job_source_pair
    ON grading_job (organization_id, attempt_id, source_sha) WHERE NOT is_dry_run AND evaluation_ref IS NULL;
CREATE UNIQUE INDEX uq_grading_job_source_pair_ref
    ON grading_job (organization_id, attempt_id, source_sha, evaluation_ref)
    WHERE NOT is_dry_run AND evaluation_ref IS NOT NULL;

ALTER TABLE challenge_target_assignment DROP CONSTRAINT challenge_target_assignment_pkey;
ALTER TABLE challenge_target_assignment
    ADD CONSTRAINT challenge_target_assignment_pkey
    PRIMARY KEY (organization_id, tests_repo, tests_path);

CREATE INDEX idx_executions_organization_status
    ON executions (organization_id, status, created_at DESC);
CREATE INDEX idx_executions_organization_student_status
    ON executions (organization_id, student_id, status);
CREATE INDEX idx_grading_job_organization_state_job
    ON grading_job (organization_id, state, job_id);
CREATE INDEX idx_grading_job_organization_attempt_created
    ON grading_job (organization_id, attempt_id, created_at DESC) WHERE NOT is_dry_run;
CREATE INDEX idx_grading_job_organization_challenge
    ON grading_job (organization_id, tests_repo, tests_path, is_dry_run, created_at);
CREATE INDEX idx_outbox_messages_organization_pending
    ON outbox_messages (organization_id, created_at) WHERE published_at IS NULL;
