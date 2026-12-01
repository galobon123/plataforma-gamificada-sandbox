-- HU-12.3-T2 — fijar la imagen, la versión de herramienta y los límites de una evaluación al aceptarla.
-- Un cambio posterior del catálogo no debe alterar con qué corre una evaluación ya aceptada.
--
-- Qué hace (solo agrega columnas; no reescribe filas existentes):
--   * grading_job.tool_snapshot: JSONB nulo con lo congelado al aceptar el job:
--     image, tool_version, cpus, pids, timeout_sec, memory_mb, max_timeout_sec y
--     max_memory_mb (todas obligatorias salvo tool_version, que puede ser nula).
--     NULL = fila anterior a esta migración, que se resuelve como hasta ahora
--     (runner_image o catálogo vivo).
--   * grading_profile.tool_version: versión de la herramienta que trae la imagen
--     (VARCHAR(50), nula; si se informa no puede ser vacía). La semilla java21-junit
--     toma el valor de images/java21-junit/VERSION.

ALTER TABLE grading_job
    ADD COLUMN tool_snapshot JSONB;

ALTER TABLE grading_profile
    ADD COLUMN tool_version VARCHAR(50);

ALTER TABLE grading_profile
    ADD CONSTRAINT chk_grading_profile_tool_version CHECK (tool_version IS NULL OR btrim(tool_version) <> '');

UPDATE grading_profile
SET tool_version = '1.2.2'
WHERE id = 'java21-junit';
