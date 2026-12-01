-- HU-10.2 (seguimiento de la review del PR #417) — corrige el backfill de V27.
--
-- Problema: V27 asignó pipeline_target_id = (SELECT id FROM pipeline_target
-- WHERE is_default) a TODAS las filas existentes. Ese default es el destino
-- GitHub Actions sembrado en V25, así que un job que ya se despachó a Jenkins
-- quedó apuntando al destino equivocado: los watchdogs (JobTimeoutStep,
-- JobRunningTimeoutStep) cancelarían contra el grader equivocado, porque el
-- router elige el pipeline por executor_kind y el destino por pipeline_target_id.
--
-- Qué hace (solo reescribe filas cuyo destino no coincide con su executor):
--   * los jobs JENKINS pasan al destino JENKINS por defecto, o al único
--     activo si no hay default;
--   * los jobs GITHUB_ACTIONS (y los que no tienen executor_kind) conservan
--     el destino GitHub, que ya es el default de V25.
--
-- Decisión cuando falta el destino (documentada, no rompe el arranque):
--   * si NO hay ningún destino JENKINS registrado, los jobs JENKINS quedan
--     apuntando al default de V25 (GitHub). No se los toca: no existe a qué
--     reasinarlos, y enmascararlos como NULL violaría la restricción NOT NULL
--     que V27 ya aplicó. Un job JENKINS sin destino JENKINS registrado es un
--     estado de configuración, no de datos: se resuelve registrando el
--     destino en el admin de destinos (HU-10.1) y re-despachando.
--   * si NO hay ningún destino por defecto (is_default), este archivo no lo
--     asume: solo reasigna JENKINS → JENKINS, y deja los no-JENKINS como
--     estén. La columna ya es NOT NULL desde V27, así que este cambio no
--     intenta volver a imponerla (V27 ya fallaría en un arranque sin default
--     antes de llegar acá).
--
-- Regla de renumeración (la de V17/V24/V28): Flyway corre con outOfOrder=false.
-- Si otra PR mergea un V31 antes, renumerar este archivo al siguiente libre.

-- Destino JENKINS a usar para el backfill: el default si existe, si no el
-- activo de menor id. Se materializa en una CTE para no repetir la subquery.
WITH jenkins_target AS (
    SELECT id
    FROM pipeline_target
    WHERE kind = 'JENKINS' AND active
    ORDER BY is_default DESC, id
    LIMIT 1
)
UPDATE grading_job
SET pipeline_target_id = (SELECT id FROM jenkins_target)
WHERE executor_kind = 'JENKINS'
  AND pipeline_target_id <> (SELECT id FROM jenkins_target);

-- Los jobs que no son JENKINS y quedaron con un destino JENKINS (imposible
-- con V27, que solo asignaba el default GitHub, pero explícito para que el
-- estado quede determinista) vuelven al destino por defecto de V25.
WITH default_target AS (
    SELECT id
    FROM pipeline_target
    WHERE is_default
    LIMIT 1)
UPDATE grading_job
SET pipeline_target_id = (SELECT id FROM default_target)
WHERE COALESCE(executor_kind, 'GITHUB_ACTIONS') <> 'JENKINS'
  AND EXISTS (SELECT 1 FROM default_target)
  AND pipeline_target_id <> (SELECT id FROM default_target);
