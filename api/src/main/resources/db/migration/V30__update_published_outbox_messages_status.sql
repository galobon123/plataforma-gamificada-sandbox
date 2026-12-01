-- Renumerada de V28 a V30 (había dos V28 en develop: #431 y #432). Idempotente a propósito.
--
-- Upgrade de una base que ya aplicó la V28 ORIGINAL de esta migración (la del outbox): Flyway falla en
-- validate porque su fila V28 de flyway_schema_history no coincide con el V28 actual (dispatch retry).
-- NO usar `flyway repair`: igualaría la fila al V28 actual y daría por aplicada una migración cuyas
-- columnas no existen. Procedimiento, con la api parada y antes de arrancar la nueva versión:
--   1. DELETE FROM flyway_schema_history WHERE version = '28' AND description = 'update published outbox messages status';
--   2. Primer arranque con SPRING_FLYWAY_OUT_OF_ORDER=true: aplica el V28 (dispatch retry) y la V30 aunque la
--      base ya tenga la V29. Sin esto Flyway aborta con "resolved migration not applied" (outOfOrder=false).
--   3. Volver a arrancar sin esa variable.
-- Si la base NO aplicó V29 todavía, alcanza con el paso 1: corren V28, V29 y V30 en orden.
-- V30 no falla por lo que ya existe (constraint e índice) y V28 (dispatch retry) solo agrega columnas.
-- Cubierto por V30OutboxMessagesPublishedStatusMigrationIntegrationTest.
-- Fix #412: Corrige el status de los mensajes de outbox ya publicados (published_at no nulo)
-- a 'PUBLISHED' y agrega una restriccion CHECK que define los estados validos del outbox:
-- PENDING (inicial), PUBLISHED (confirmado por Kafka) y QUARANTINED (reservado para cuarentena).
UPDATE outbox_messages
   SET status = 'PUBLISHED'
 WHERE published_at IS NOT NULL;

ALTER TABLE outbox_messages
    DROP CONSTRAINT IF EXISTS chk_outbox_messages_status;

ALTER TABLE outbox_messages
    ADD CONSTRAINT chk_outbox_messages_status
    CHECK (status IN ('PENDING', 'PUBLISHED', 'QUARANTINED'));

-- Al transicionar a PUBLISHED, el indice previo (aggregate_id, type, status) de V11
-- dejaba libre la clave PENDING, permitiendo filas duplicadas en reintentos posteriores.
-- Se reemplaza por un indice que no incluye la columna mutable status.
DROP INDEX IF EXISTS uq_outbox_execution_completed_aggregate_type_status;

CREATE UNIQUE INDEX IF NOT EXISTS uq_outbox_execution_completed_aggregate_type
    ON outbox_messages (aggregate_id, type)
    WHERE type = 'ExecutionCompleted';
