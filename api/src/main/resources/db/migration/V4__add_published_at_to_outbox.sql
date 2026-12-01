ALTER TABLE outbox_messages
    ADD COLUMN published_at TIMESTAMP WITH TIME ZONE NULL;

-- Indice parcial: el relay solo lee filas pendientes de publicar (T-01-08),
-- ordenadas por created_at (06-api.md §6). Se mantiene idx_outbox_messages_status
-- porque sigue siendo util para otras consultas por status.
CREATE INDEX idx_outbox_messages_pending ON outbox_messages(created_at) WHERE published_at IS NULL;
