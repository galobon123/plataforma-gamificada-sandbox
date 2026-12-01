-- Component stacks of the frozen composition on the grading job (web service grading).
-- The execution request may carry component_stacks, Practical's stack_id for each component of the composition it
-- grades. They are the authority on the runner kind of the job and must live from accept to claim and result, so
-- the job keeps them as a JSON object {"<component_id>": "<stack_id>"}.
-- Nullable, no default, no backfill: existing rows and every request without component_stacks keep NULL.
-- V52 after V51 (publication identity); versions must stay continuous (FlywayMigrationConventionsTest).

ALTER TABLE grading_job
    ADD COLUMN component_stacks JSONB;
