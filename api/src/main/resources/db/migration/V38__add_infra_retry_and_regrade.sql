-- Issue #555 — reintento automático de un INFRA_ERROR del agente y re-ejecución
-- explícita de una ejecución terminada en INTERNAL_ERROR.
--
-- Qué hace (solo agrega; no reescribe filas existentes):
--   * grading_job.infra_retry_count: reintentos automáticos de un INFRA_ERROR con
--     causa reintentable que entregó el agente (tope 1). Columna aparte: retry_count
--     cuenta descargas, dispatch_retry_count cuenta despachos y redispatch_count
--     cuenta cambios de CI (V34), y reutilizar este último rutearía el reintento a
--     la otra CI.
--   * grading_job.regrade_count: re-ejecuciones pedidas por el docente sobre la
--     misma fila del job. La fila no se duplica: uq_grading_job_execution_id (V13) y
--     uq_grading_job_source_pair (V24) impiden un segundo job para el mismo intento y sha.
--   * outbox_messages.run_number: número de corrida del evento. El índice único de
--     ExecutionCompleted (V30) era (aggregate_id, type) y descartaba en silencio el
--     evento del re-run; pasa a incluir la corrida. La corrida original es la 0.
--   * execution_regrade: la Idempotency-Key del re-run. Tabla aparte, porque
--     executions.idempotency_key es de las entregas del alumno.
--
-- Regla de renumeración (la de V17/V24): Flyway corre con outOfOrder=false. Si otra PR
-- mergea un V38 antes, renumerar este archivo al siguiente libre.

ALTER TABLE grading_job
    ADD COLUMN infra_retry_count INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN regrade_count     INTEGER NOT NULL DEFAULT 0;

ALTER TABLE outbox_messages
    ADD COLUMN run_number INTEGER NOT NULL DEFAULT 0;

DROP INDEX IF EXISTS uq_outbox_execution_completed_aggregate_type;

CREATE UNIQUE INDEX uq_outbox_execution_completed_aggregate_type_run
    ON outbox_messages (aggregate_id, type, run_number)
    WHERE type = 'ExecutionCompleted';

CREATE TABLE execution_regrade (
    idempotency_key VARCHAR(100) PRIMARY KEY,
    execution_id    UUID         NOT NULL REFERENCES executions(id),
    requested_by    VARCHAR(100) NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_execution_regrade_execution_id ON execution_regrade (execution_id);
