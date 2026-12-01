-- HU-12.2-T2 — una entrega, varias corridas por evaluation_ref (D34, D49).
-- Una misma entrega (attempt_id, source_sha) puede tener un job por evaluation_ref
-- (p. ej. la corrección y un análisis estático). evaluation_ref es opcional:
-- los jobs sin ref (Practical hoy) se comportan como siempre.
--
-- Qué hace:
--   * agrega grading_job.evaluation_ref (nullable; las filas existentes quedan en NULL);
--   * reemplaza el índice único de V24 por dos parciales de jobs reales:
--     sin ref, un job por (attempt_id, source_sha) como hasta ahora;
--     con ref, un job por (attempt_id, source_sha, evaluation_ref).
--   Los dry-run quedan fuera de ambos, igual que en V24.

ALTER TABLE grading_job
    ADD COLUMN evaluation_ref VARCHAR(100);

DROP INDEX uq_grading_job_source_pair;
CREATE UNIQUE INDEX uq_grading_job_source_pair
    ON grading_job (attempt_id, source_sha)
    WHERE NOT is_dry_run AND evaluation_ref IS NULL;
CREATE UNIQUE INDEX uq_grading_job_source_pair_ref
    ON grading_job (attempt_id, source_sha, evaluation_ref)
    WHERE NOT is_dry_run AND evaluation_ref IS NOT NULL;
