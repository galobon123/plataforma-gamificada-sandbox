-- Practical publication identity on the grading job (composition contract, option A).
-- The execution request may carry the publication_id and publication_revision of the Practical freeze it
-- grades. Both columns are nullable: existing rows and every legacy or v1 request keep NULL in both.
-- They travel together, so a row holds both or neither.
-- V50 after PR #679's V49 (drop TUP organization defaults); versions must stay continuous
-- (FlywayMigrationConventionsTest). The agreed order gives open PR #673 V50 and this migration V51: whichever of
-- #673 and #678 merges second renumbers.

ALTER TABLE grading_job
    ADD COLUMN publication_id VARCHAR(36),
    ADD COLUMN publication_revision VARCHAR(64);

ALTER TABLE grading_job
    ADD CONSTRAINT chk_grading_job_publication_pair
    CHECK ((publication_id IS NULL) = (publication_revision IS NULL));
