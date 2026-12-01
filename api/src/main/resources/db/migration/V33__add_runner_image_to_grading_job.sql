-- Issue #396 — guardar qué imagen del runner corrió cada job.
-- La imagen del runner se resuelve del catálogo al momento de construir el
-- manifiesto y hasta ahora no se guardaba. Si el digest del catálogo cambia,
-- no se podía auditar con qué imagen exacta se corrigió una entrega.
--
-- Qué hace (solo agrega columna; no toca ni reescribe filas existentes):
--   * runner_image: referencia a la imagen del runner fijada por digest SHA-256
--     utilizada para evaluar la entrega (VARCHAR(300), nula para filas existentes).
--
-- Nota sobre executor_kind: la columna executor_kind VARCHAR(20) ya existe en
-- grading_job desde V13.
--
-- Regla de renumeración: Flyway corre con outOfOrder=false.
-- Renumerado a V33 tras el merge de PR #510 (V32__index_outbox_messages_published_at.sql).

ALTER TABLE grading_job
    ADD COLUMN runner_image VARCHAR(300);
