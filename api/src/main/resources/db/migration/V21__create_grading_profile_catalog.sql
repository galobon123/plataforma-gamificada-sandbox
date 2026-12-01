-- HU-8.1-T2 Creación del catálogo de perfiles de corrección con semilla java21-junit
-- Fuente del esquema: doc-sandbox/arquitectura/02-arquitectura.md §6 "Catálogo de perfiles"

CREATE TABLE grading_profile (
    id VARCHAR(50) PRIMARY KEY,
    display_name VARCHAR(100) NOT NULL,
    active BOOLEAN NOT NULL DEFAULT FALSE,
    image VARCHAR(300) NOT NULL,
    desktop_toolchain_image VARCHAR(300),
    desktop_alignment_note TEXT,
    cpus NUMERIC(6,2) NOT NULL,
    pids INTEGER NOT NULL,
    default_timeout_sec INTEGER NOT NULL,
    default_memory_mb INTEGER NOT NULL,
    max_timeout_sec INTEGER NOT NULL,
    max_memory_mb INTEGER NOT NULL,
    timeout_options_sec JSONB NOT NULL,
    memory_options_mb JSONB NOT NULL,
    card_types JSONB NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_grading_profile_id CHECK (id ~ '^[a-z0-9][a-z0-9-]*$'),
    CONSTRAINT chk_grading_profile_image CHECK (image ~ '^.+@sha256:[0-9a-f]{64}$'),
    CONSTRAINT chk_grading_profile_toolchain CHECK (desktop_toolchain_image IS NULL OR desktop_toolchain_image ~ '^.+@sha256:[0-9a-f]{64}$'),
    CONSTRAINT chk_grading_profile_cpus CHECK (cpus > 0 AND cpus <= 1024),
    CONSTRAINT chk_grading_profile_pids CHECK (pids BETWEEN 1 AND 1048576),
    CONSTRAINT chk_grading_profile_timeouts CHECK (default_timeout_sec >= 1 AND default_timeout_sec <= max_timeout_sec AND max_timeout_sec <= 3600),
    CONSTRAINT chk_grading_profile_memory CHECK (default_memory_mb >= 1 AND default_memory_mb <= max_memory_mb AND max_memory_mb <= 65536),
    CONSTRAINT chk_grading_profile_json CHECK (
        jsonb_typeof(timeout_options_sec) = 'array'
        AND jsonb_typeof(memory_options_mb) = 'array'
        AND jsonb_typeof(card_types) = 'array'
        AND jsonb_array_length(card_types) > 0
    )
);

INSERT INTO grading_profile (
    id, display_name, active, image, desktop_toolchain_image, desktop_alignment_note,
    cpus, pids, default_timeout_sec, default_memory_mb, max_timeout_sec, max_memory_mb,
    timeout_options_sec, memory_options_mb, card_types
) VALUES (
    'java21-junit',
    'Java 21 + JUnit 5',
    TRUE,
    'ghcr.io/lautarogperez/ms-sandbox-java21-runner@sha256:ebc3624fd58a40d7fb4a5d7b3f41eedd8cf4017e11ea2a5ec959efda2f93442d',
    NULL,
    'The grading image and the desktop toolchain differ; see decision 2 in doc-sandbox/arquitectura/02-arquitectura.md.',
    2,
    512,
    120,
    1024,
    120,
    1024,
    '[10, 20, 30, 60, 120]'::jsonb,
    '[256, 512, 1024]'::jsonb,
    '[{"id":"methods","label":"Métodos específicos de una clase","selectors":[{"field":"classes","label":"Clase","format":"java-binary-name","min":1,"max":1},{"field":"methods","label":"Métodos","format":"java-identifier","min":1,"max":100}]},{"id":"class","label":"Clase completa","selectors":[{"field":"classes","label":"Clase","format":"java-binary-name","min":1,"max":1}]}]'::jsonb
);
