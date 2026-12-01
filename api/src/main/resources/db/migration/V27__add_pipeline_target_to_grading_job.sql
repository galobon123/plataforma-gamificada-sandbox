-- HU-10.2-T1 — Destino del job de corrección.
-- Cada grading_job guarda el pipeline_target con el que se despachó, así
-- despachar, buscar la corrida y cancelar dejan de depender del destino por
-- defecto vigente (decisión 11: cambiar el default no redespacha los jobs en
-- curso) y un destino en uso no se puede borrar (SANDBOX_PIPELINE_TARGET_IN_USE).
--
-- Qué hace:
--   * agrega pipeline_target_id con FK a pipeline_target(id) ON DELETE RESTRICT;
--   * hace backfill de las filas existentes al destino por defecto que sembró V25;
--   * la deja NOT NULL y agrega el índice que el chequeo de borrado de la FK usa.
--
-- En esta HU el destino es siempre el por defecto; HU-10.5 suma el del desafío.
--
-- Regla de renumeración (la misma que dejó V24): Flyway corre con
-- outOfOrder=false, así que una versión menor aplicada después de una mayor
-- rompe el arranque. V27 es PROVISORIA: si al abrir la PR otra rama reservó
-- este número o V25/V26 aún no se mergearon, renumerar este archivo al
-- siguiente libre antes del merge.

ALTER TABLE grading_job
    ADD COLUMN pipeline_target_id BIGINT;

UPDATE grading_job
    SET pipeline_target_id = (SELECT id FROM pipeline_target WHERE is_default)
    WHERE pipeline_target_id IS NULL;

ALTER TABLE grading_job
    ALTER COLUMN pipeline_target_id SET NOT NULL,
    ADD CONSTRAINT fk_grading_job_pipeline_target
        FOREIGN KEY (pipeline_target_id) REFERENCES pipeline_target(id) ON DELETE RESTRICT;

CREATE INDEX idx_grading_job_pipeline_target ON grading_job (pipeline_target_id);
