-- Short detail of an infrastructure failure on the grading job.
-- failure_cause keeps only the machine kind (for example download_rejected); the explanatory text the coordinator
-- logs when it gives a job up was lost once the container logs rotated, so the job keeps it, capped at 500 characters.
-- Nullable, no default, no backfill: existing rows and every failure without a detail keep NULL.
-- The detail never carries response bodies of external services and is not exposed in any API response.
-- V55 after V54 (java21 spring grading profile); versions must stay continuous (FlywayMigrationConventionsTest).

ALTER TABLE grading_job
    ADD COLUMN failure_detail VARCHAR(500);
