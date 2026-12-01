-- Issue #422 — tope y espera para el despacho transitorio de un job PENDING.
-- Hasta ahora un TransientDispatchException (5xx, red, rate limit) dejaba el
-- job en PENDING sin contar el intento: se reintentaba cada ciclo sin tope.
--
-- Qué hace (solo agrega columnas; no toca ni reescribe filas existentes):
--   * dispatch_retry_count: intentos de despacho ya gastados, separado de
--     retry_count (descargas) para que un tropiezo de descarga no consuma el
--     presupuesto del despacho. Default 0, así que las filas existentes
--     arrancan sin intentos gastados.
--   * next_retry_at: antes de esta hora el job PENDING no se reclama. Lo fija
--     cada intento contado (descarga o despacho) con la espera que calcula
--     RetryPolicy, que incluye el Retry-After. NULL = reclamable ya.
--
-- Sin GRANT: el único rol con permisos por columna (sandbox_correccion) se
-- retiró en V19; la api escribe con el dueño de la tabla.
-- Sin índice nuevo: el reclamo sigue recorriendo idx_grading_job_state_job_id
-- (state, job_id) y next_retry_at es un filtro más sobre esas filas.
--
-- Regla de renumeración (la de V17/V24): Flyway corre con outOfOrder=false.
-- Si otra PR mergea un V28 antes, renumerar este archivo al siguiente libre.

ALTER TABLE grading_job
    ADD COLUMN dispatch_retry_count INTEGER                  NOT NULL DEFAULT 0,
    ADD COLUMN next_retry_at        TIMESTAMP WITH TIME ZONE;
