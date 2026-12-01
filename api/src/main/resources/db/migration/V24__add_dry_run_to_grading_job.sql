-- HU-9.2-T1 — representación del dry-run en grading_job.
-- Un dry-run (prueba del borrador del docente con la solución modelo) es una
-- fila de grading_job con is_dry_run = true y SIN fila en executions. Así
-- reutiliza el reclamo, el manifiesto, las rutas del agente, los watchdogs y
-- la retención del camino real.
--
-- Qué hace:
--   * agrega is_dry_run (default false, por eso las filas existentes quedan
--     como jobs reales), draft_config, config_sha256 y requested_by;
--   * el CHECK exige draft_config y config_sha256 en un dry-run, y los
--     prohíbe (junto con requested_by) en un job real;
--   * reemplaza el índice único de V17 por uno parcial (WHERE NOT is_dry_run):
--     dos dry-runs pueden compartir (attempt_id, source_sha), dos jobs reales no;
--   * agrega el índice por desafío que usan HU-10.3 y HU-9.4.
--
-- Regla de renumeración (la misma que dejó V17): Flyway corre con
-- outOfOrder=false, así que una versión menor aplicada después de una mayor
-- rompe el arranque. V24 es PROVISORIA: V21, V22 y V23 están reservadas por
-- PRs abiertas. Si al abrir la PR alguna de ellas no se mergeó o cambió de
-- número, renumerar este archivo al siguiente libre antes del merge.

ALTER TABLE grading_job
    ADD COLUMN is_dry_run    BOOLEAN      NOT NULL DEFAULT FALSE,
    ADD COLUMN draft_config  TEXT,
    ADD COLUMN config_sha256 VARCHAR(64),
    ADD COLUMN requested_by  VARCHAR(100);

ALTER TABLE grading_job
    ADD CONSTRAINT chk_grading_job_dry_run_columns CHECK (
        (is_dry_run AND draft_config IS NOT NULL AND config_sha256 IS NOT NULL)
        OR (NOT is_dry_run AND draft_config IS NULL AND config_sha256 IS NULL AND requested_by IS NULL));

DROP INDEX uq_grading_job_source_pair;
CREATE UNIQUE INDEX uq_grading_job_source_pair ON grading_job (attempt_id, source_sha) WHERE NOT is_dry_run;

CREATE INDEX idx_grading_job_challenge ON grading_job (tests_repo, tests_path, is_dry_run, created_at);
