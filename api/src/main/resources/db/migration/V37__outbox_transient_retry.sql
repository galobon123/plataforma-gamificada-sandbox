-- Reintento con espera para fallos transitorios del relay del outbox (issue #563).
-- next_retry_at: la fila no se vuelve a tomar hasta ese instante.
-- transient_failures: fallos transitorios consecutivos (alimenta el backoff); no cuenta para
-- app.outbox.relay.max-attempts, que solo cuenta fallos de contrato (columna attempts).
ALTER TABLE outbox_messages
    ADD COLUMN next_retry_at TIMESTAMP WITH TIME ZONE NULL,
    ADD COLUMN transient_failures INTEGER NOT NULL DEFAULT 0;
