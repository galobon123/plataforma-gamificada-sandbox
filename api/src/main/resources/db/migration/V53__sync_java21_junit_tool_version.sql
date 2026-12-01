-- PR #687 added the H2 jar to images/java21-junit and bumped its VERSION to 1.2.3,
-- but V44 seeded the java21-junit profile with 1.2.2. The seeded profile must report
-- the version of the image it runs (RunnerImageDefaultsConsistencyTest and
-- V44ToolSnapshotMigrationIntegrationTest), so bring already-migrated databases in line.
-- Only rows still holding the old seed value are touched: an operator may have set a
-- different tool_version through the admin API and that value must be preserved.

UPDATE grading_profile
SET tool_version = '1.2.3',
    updated_at = CURRENT_TIMESTAMP
WHERE id = 'java21-junit'
  AND tool_version = '1.2.2';
