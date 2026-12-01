-- HU-5.6-T9: registro de los tokens por job que firma el Sandbox para el agente de Jenkins.
-- Sin FK a grading_job: el paquete security no depende del esquema de grading.
-- used_at guarda el "ya usado" (uso unico); revoked_at lo marca un nuevo issue o un revoke.
-- Sin GRANT: el dueno del esquema es la api, igual que github_dispatches (V14).
CREATE TABLE agent_job_token (
    jti        UUID PRIMARY KEY,
    job_id     BIGINT NOT NULL,
    issued_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    used_at    TIMESTAMP WITH TIME ZONE,
    revoked_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT ck_agent_job_token_expiry CHECK (expires_at > issued_at)
);

CREATE INDEX idx_agent_job_token_live_job
    ON agent_job_token (job_id)
    WHERE used_at IS NULL AND revoked_at IS NULL;

CREATE INDEX idx_agent_job_token_expires_at ON agent_job_token (expires_at);
