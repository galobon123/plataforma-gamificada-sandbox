-- Purga de filas publicadas de outbox_messages (issue #398).
-- Indice parcial: la purga filtra por status = 'PUBLISHED' y published_at < cutoff,
-- por lo que un indice sobre published_at donde published_at no es nulo acelera
-- la seleccion de candidatos antiguos sin indexar las filas pendientes (que ya
-- cuentan con idx_outbox_messages_pending).
CREATE INDEX idx_outbox_messages_published_at ON outbox_messages (published_at)
    WHERE published_at IS NOT NULL;
