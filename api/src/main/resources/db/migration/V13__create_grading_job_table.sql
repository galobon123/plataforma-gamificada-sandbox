-- HU-2.1-T1 (tabla) y HU-2.1-T5 (rol de base) — E2, núcleo del coordinador.
-- Fuente del esquema: desglose-sprint-specs/E2-nucleo-coordinador.md, tarea
-- HU-2.1-T1. El orden de las columnas sigue el orden de los bullets de la
-- spec (Identidad → Entrada → Estado → Despacho y reclamo → Material y
-- resultado) para que la revisión sea un diff contra la historia.
--
-- PostgreSQL pasa a ser la cola de trabajos: el coordinador reclama con
-- FOR UPDATE SKIP LOCKED (HU-2.3-T2, mismo patrón que
-- SpringDataOutboxRepository) y el ciclo de vida vive en filas, no en
-- mensajes.

CREATE TABLE grading_job (
    -- =====================================================================
    -- Identidad
    -- =====================================================================
    -- Clave interna, uno por ejecución aunque haya reintentos o redespachos.
    -- BIGSERIAL igual que execution_files (V5): además de identificar, define
    -- el orden de despacho — ORDER BY job_id es FIFO sin columna extra.
    job_id BIGSERIAL PRIMARY KEY,

    -- Clave pública, única por ejecución (HU-2.1-T4).
    execution_id UUID NOT NULL,

    -- =====================================================================
    -- Entrada (contrato HU-1.1, E1)
    -- =====================================================================
    -- Formatos que valida el código (HU-1.1-T2): sha = 40 hex en minúscula,
    -- repo = owner/nombre sin esquema ni espacios, tests.path = ruta relativa
    -- sin ".." ni "/" inicial. Acá solo acotamos el largo máximo: la spec dice
    -- que los nombres se ajustan a la convención de la base.
    attempt_id VARCHAR(100) NOT NULL,
    source_repo VARCHAR(200) NOT NULL,
    source_sha VARCHAR(40) NOT NULL,
    tests_repo VARCHAR(200) NOT NULL,
    tests_sha VARCHAR(40) NOT NULL,
    tests_path VARCHAR(500) NOT NULL,
    profile_id VARCHAR(50) NOT NULL,

    -- =====================================================================
    -- Estado (HU-2.1-T2)
    -- =====================================================================
    -- Los 6 estados de la máquina; el CHECK es defensa en profundidad: la
    -- transición válida la valida el código (T2), la base no deja basura.
    state VARCHAR(20) NOT NULL DEFAULT 'PENDING',

    -- T1 pide "contadores de reintento" (plural). En este sprint no hay
    -- redespacho (HU-2.4 es terminal), así que con uno alcanza; si aparece el
    -- redespacho, agregar otro contador es un ALTER de una línea.
    retry_count INTEGER NOT NULL DEFAULT 0,

    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    -- Nulos hasta que ocurren: HU-2.4 mide los T minutos del despacho sin
    -- manifiesto contra dispatched_at y el timeout de RUNNING contra
    -- claimed_at. Sin estas columnas esas dos historias no se implementan.
    dispatched_at TIMESTAMP WITH TIME ZONE,
    claimed_at TIMESTAMP WITH TIME ZONE,
    completed_at TIMESTAMP WITH TIME ZONE,
    -- Purga de la fila con retención acotada tras el estado terminal
    -- (E1 HU-1.2: "los tarballs ... con retención acotada"). Lo calcula y
    -- escribe el coordinador.
    retention_until TIMESTAMP WITH TIME ZONE,

    -- No figura en T1 pero es la convención del repo (V1) y V12 volvió
    -- NOT NULL el equivalente en executions.
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    -- =====================================================================
    -- Despacho y reclamo
    -- =====================================================================
    -- ExecutorKind de HU-2.2-T1: GITHUB_ACTIONS | JENKINS | LOCAL_DOCKER.
    executor_kind VARCHAR(20),

    -- Recibo del despacho (HU-2.2-T2): puede ser nulo porque Actions con la
    -- API por defecto devuelve 204 sin id de corrida (HU-5.1-T2).
    workflow_run_id VARCHAR(100),

    -- Identidad de la corrida que ganó el manifiesto (claims run_id /
    -- run_attempt del token OIDC, HU-3.1-T6). Nulos hasta que alguien reclama.
    claimed_run_id VARCHAR(100),
    claimed_run_attempt INTEGER,

    -- =====================================================================
    -- Material y resultado
    -- =====================================================================
    -- Nulos A PROPÓSITO: el job nace PENDING y el coordinador descarga los
    -- dos tarballs y lee el grading.yml del tarball de tests después
    -- (HU-2.3-T3, pasos 1 y 2), así que no pueden ser NOT NULL.
    source_tarball BYTEA,
    tests_tarball BYTEA,
    -- El grading.yml leído del tarball de tests (HU-4.1 lo valida).
    grading_config JSONB,

    -- JSON del resultado normalizado; incluye el status informado por el
    -- agente (COMPLETED, TIMEOUT, OOM, INFRA_ERROR) — HU-4.4.
    result JSONB,

    -- Dos columnas, no una: HU-4.2-T4 pide score_earned y score_max en el
    -- job y HU-7.1 los expone como score { earned, max } en el evento.
    -- SIN escala: NUMERIC(10,2) redondearía en silencio al insertar; la
    -- suma ya entra redondeada a 2 decimales desde HU-4.2.
    score_earned NUMERIC,
    score_max NUMERIC,

    CONSTRAINT chk_grading_job_state CHECK (state IN (
        'PENDING', 'DISPATCHED', 'RUNNING', 'COMPLETED',
        'INFRA_FAILED', 'TIMED_OUT'))
);

-- Despacho (HU-2.3-T2): WHERE state = 'PENDING' ORDER BY job_id
-- FOR UPDATE SKIP LOCKED. Compuesto a propósito: state acota el rango y
-- job_id ordena dentro de él, así el plan recorre el índice en orden y corta
-- en el tamaño del lote en vez de ordenar filas en memoria.
CREATE INDEX idx_grading_job_state_job_id ON grading_job (state, job_id);

-- HU-2.1-T4: un execution_id <-> un job_id. El índice único además es el que
-- atiende GET /api/sandbox/executions/{id} sobre el camino nuevo.
CREATE UNIQUE INDEX uq_grading_job_execution_id ON grading_job (execution_id);

-- ---------------------------------------------------------------------------
-- Roles (HU-2.1-T5)
-- ---------------------------------------------------------------------------
-- Los roles son del clúster, no de la base: el bloque DO los crea idempotente
-- (mismo criterio que V6). Este archivo solo define sandbox_correccion; V6 ya
-- creó sandbox_worker en este historial (Flyway siempre corre V6 antes que
-- V13). El coordinador (dentro de api) sigue con sandbox_user: el rol propio
-- es SOLO para el módulo de corrección (E2, "Decisión del equipo").

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sandbox_correccion') THEN
        CREATE ROLE sandbox_correccion LOGIN PASSWORD 'sandbox_correccion_password'
            NOSUPERUSER NOCREATEDB NOCREATEROLE;
    END IF;
END
$$;

-- Acceso al esquema donde viven las tablas del sandbox.
GRANT USAGE ON SCHEMA public TO sandbox_correccion;

-- Limpia y re-otorga (mismo criterio que V6/V10): si esta sección se
-- re-ejecuta, el rol queda con exactamente los mismos permisos. La migración
-- completa no es re-ejecutable (empieza con CREATE TABLE); Flyway la corre
-- una sola vez.
REVOKE ALL ON grading_job FROM sandbox_correccion;

-- SELECT del manifiesto y el material (HU-2.1-T5: "leer manifiesto y
-- tarballs"). Van state, claimed_run_id y claimed_run_attempt además porque
-- Postgres exige SELECT sobre toda columna que aparezca en el WHERE de un
-- UPDATE: sin state/claimed_run_id, ni el reclamo (HU-3.1-T2) ni la
-- aceptación atómica (HU-2.1-T3) pasarían aunque el UPDATE esté permitido.
-- Sin executor_kind / workflow_run_id / dispatch timestamps / retention:
-- eso es del coordinador, el módulo ni lo lee.
GRANT SELECT (
    job_id, execution_id, attempt_id, profile_id,
    source_repo, source_sha, tests_repo, tests_sha, tests_path,
    grading_config, source_tarball, tests_tarball,
    state, claimed_run_id, claimed_run_attempt
) ON grading_job TO sandbox_correccion;

-- UPDATE acotado por columna. Sin INSERT (el job lo crea el coordinador,
-- dueño de la tabla) y SIN DELETE, que la historia prohíbe.
-- claimed_at y completed_at están acá porque el módulo es el dueño de las dos
-- transiciones que los llenan (DISPATCHED -> RUNNING al reclamar y RUNNING ->
-- COMPLETED al aceptar): sin este permiso quedarían nulos para siempre, nadie
-- más los escribe.
-- OJO: updated_at NO está en la lista (igual que el pedido de HU-2.1-T5). Si
-- el repository del módulo escribe "updated_at = now()" en el mismo UPDATE,
-- Postgres tira permission denied; hay que agregarlo acá (así hizo V6 con
-- sandbox_worker) o sacarlo del SET.
GRANT UPDATE (
    state, result, score_earned, score_max,
    claimed_run_id, claimed_run_attempt, claimed_at, completed_at
) ON grading_job TO sandbox_correccion;
