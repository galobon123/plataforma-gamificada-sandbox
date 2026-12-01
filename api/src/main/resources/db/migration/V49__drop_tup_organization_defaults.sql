-- Scoped rows require an explicit organization: drop the TUP defaults that V46 left for legacy direct writers.
-- Existing rows keep the organization V46 assigned; the TUP row in organization_status is kept on purpose.
ALTER TABLE executions ALTER COLUMN organization_id DROP DEFAULT;
ALTER TABLE grading_job ALTER COLUMN organization_id DROP DEFAULT;
ALTER TABLE outbox_messages ALTER COLUMN organization_id DROP DEFAULT;
ALTER TABLE challenge_target_assignment ALTER COLUMN organization_id DROP DEFAULT;
