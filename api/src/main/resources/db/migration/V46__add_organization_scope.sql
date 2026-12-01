-- Establish a durable organization scope while assigning existing rows to TUP.
CREATE TABLE organization_status (
    organization_id UUID PRIMARY KEY,
    status VARCHAR(20) NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_organization_status_status CHECK (status IN ('ACTIVE', 'SUSPENDED'))
);

ALTER TABLE executions ADD COLUMN organization_id UUID;
ALTER TABLE grading_job ADD COLUMN organization_id UUID;
ALTER TABLE outbox_messages ADD COLUMN organization_id UUID;
ALTER TABLE challenge_target_assignment ADD COLUMN organization_id UUID;

UPDATE executions SET organization_id = '00000000-0000-4000-8000-000000000001';
UPDATE grading_job j SET organization_id = COALESCE(
    (SELECT e.organization_id FROM executions e WHERE e.id = j.execution_id),
    '00000000-0000-4000-8000-000000000001');
UPDATE outbox_messages o SET organization_id = COALESCE(
    (SELECT e.organization_id FROM executions e WHERE e.id = o.aggregate_id),
    '00000000-0000-4000-8000-000000000001');
UPDATE challenge_target_assignment
    SET organization_id = '00000000-0000-4000-8000-000000000001';

INSERT INTO organization_status (organization_id, status)
VALUES ('00000000-0000-4000-8000-000000000001', 'ACTIVE');

ALTER TABLE executions ALTER COLUMN organization_id SET NOT NULL;
ALTER TABLE grading_job ALTER COLUMN organization_id SET NOT NULL;
ALTER TABLE outbox_messages ALTER COLUMN organization_id SET NOT NULL;
ALTER TABLE challenge_target_assignment ALTER COLUMN organization_id SET NOT NULL;

-- Keep legacy direct writers in TUP through 2026-12-31; application writes provide context explicitly.
-- A follow-up migration must drop these defaults before MULTI_ORG_MODE is enabled.
ALTER TABLE executions ALTER COLUMN organization_id SET DEFAULT '00000000-0000-4000-8000-000000000001';
ALTER TABLE grading_job ALTER COLUMN organization_id SET DEFAULT '00000000-0000-4000-8000-000000000001';
ALTER TABLE outbox_messages ALTER COLUMN organization_id SET DEFAULT '00000000-0000-4000-8000-000000000001';
ALTER TABLE challenge_target_assignment
    ALTER COLUMN organization_id SET DEFAULT '00000000-0000-4000-8000-000000000001';
