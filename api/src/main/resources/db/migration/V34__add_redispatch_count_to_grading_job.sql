-- HU-5.6-T8: redespacho a la otra CI cuando un job no puede arrancar.
--
-- Agrega redispatch_count: cuántas veces el job ya cambió de CI. Un job
-- cambia UNA sola vez en total (por el camino DISPATCHED sin claim o por el
-- de reintentos de despacho agotados), así que los UPDATE guardados exigen
-- redispatch_count = 0. Solo agrega la columna; las filas existentes
-- arrancan en 0.

ALTER TABLE grading_job
    ADD COLUMN redispatch_count INTEGER NOT NULL DEFAULT 0;
