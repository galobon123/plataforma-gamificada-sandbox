-- HU-10.1-T1 Execution targets table and default GitHub Actions seed.

CREATE TABLE pipeline_target (
    id                       BIGSERIAL    PRIMARY KEY,
    name                     VARCHAR(100) NOT NULL,
    kind                     VARCHAR(20)  NOT NULL,
    repo                     VARCHAR(200) NOT NULL,
    workflow                 VARCHAR(200) NOT NULL,
    ref                      VARCHAR(100) NOT NULL DEFAULT 'main',
    base_url                 VARCHAR(300),
    credential_ref           VARCHAR(100) NOT NULL,
    oidc_repository_id       VARCHAR(20),
    oidc_repository_owner_id VARCHAR(20),
    active                   BOOLEAN      NOT NULL DEFAULT TRUE,
    is_default               BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at               TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at               TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by               VARCHAR(100),
    CONSTRAINT chk_pipeline_target_kind CHECK (kind IN ('GITHUB_ACTIONS', 'JENKINS')),
    CONSTRAINT chk_pipeline_target_default_active CHECK (NOT is_default OR active),
    CONSTRAINT chk_pipeline_target_jenkins_url CHECK (kind <> 'JENKINS' OR base_url IS NOT NULL),
    CONSTRAINT chk_pipeline_target_credential_ref CHECK (credential_ref ~ '^env:[A-Z][A-Z0-9_]{2,63}$')
);

CREATE UNIQUE INDEX uq_pipeline_target_default ON pipeline_target (is_default) WHERE is_default;
CREATE UNIQUE INDEX uq_pipeline_target_name ON pipeline_target (lower(name));

INSERT INTO pipeline_target (name, kind, repo, workflow, ref, credential_ref, active, is_default)
VALUES ('GitHub Actions (default)', 'GITHUB_ACTIONS', 'usuario-demo/tpi-grading-pipeline', 'grade.yml', 'main', 'env:GITHUB_ACTIONS_TOKEN', TRUE, TRUE);
