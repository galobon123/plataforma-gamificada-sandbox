-- HU-8.2 / Issue #403: Auditoría persistente de las mutaciones de perfiles de corrección.
-- Fuente: doc-sandbox/arquitectura/02-arquitectura.md §6 "Catálogo de perfiles"

CREATE TABLE grading_profile_audit (
    id BIGSERIAL PRIMARY KEY,
    profile_id VARCHAR(50) NOT NULL,
    action VARCHAR(50) NOT NULL,
    author VARCHAR(100) NOT NULL,
    before_state JSONB,
    after_state JSONB,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_grading_profile_audit_profile_created
    ON grading_profile_audit (profile_id, created_at);
