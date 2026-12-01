-- #747: seconds a RUNNING job may take, written when the job is claimed.
-- A schema_version 3 (per-component) job runs its selected components one after another, one container each, so
-- its real duration is about the sum of the per-container deadlines and not the single timeoutSec of its config.
-- The stale-RUNNING watchdog reads this column first and falls back to the configured timeout when it is NULL.
-- Nullable, no default, no backfill: a v1 or v2 job, a job not claimed yet and every existing row keep NULL.
-- Cleared together with claimed_at when a job goes back to PENDING, so a stale budget never outlives its claim.
-- V57 after V56 (component_tool_snapshots); versions must stay continuous (FlywayMigrationConventionsTest).

ALTER TABLE grading_job
    ADD COLUMN run_budget_sec INTEGER;

ALTER TABLE grading_job
    ADD CONSTRAINT chk_grading_job_run_budget_sec CHECK (run_budget_sec IS NULL OR run_budget_sec > 0);
