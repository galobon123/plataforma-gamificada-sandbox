-- Cuarentena persistente de filas venenosas del outbox (issue #397).
-- Agrega columnas de conteo de reintentos, ultimo error y marca temporal de cuarentena.
ALTER TABLE outbox_messages
    ADD COLUMN attempts INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN last_error TEXT NULL,
    ADD COLUMN quarantined_at TIMESTAMP WITH TIME ZONE NULL;

-- Actualiza el indice parcial para excluir filas en cuarentena del relay (issue #397).
-- Solo se indexan filas no publicadas (published_at IS NULL) y fuera de cuarentena (status != 'QUARANTINED').
DROP INDEX IF EXISTS idx_outbox_messages_pending;

CREATE INDEX idx_outbox_messages_pending ON outbox_messages (created_at, id)
    WHERE published_at IS NULL AND status != 'QUARANTINED';
