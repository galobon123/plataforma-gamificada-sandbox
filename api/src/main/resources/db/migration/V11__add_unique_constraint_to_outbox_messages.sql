-- T-10-03: La idempotencia aplica al evento nuevo ExecutionCompleted. El índice
-- parcial evita imponer retroactivamente esta regla sobre WorkRequested u otros
-- tipos que puedan contener duplicados históricos legítimos.
CREATE UNIQUE INDEX uq_outbox_execution_completed_aggregate_type_status
    ON outbox_messages (aggregate_id, type, status)
    WHERE type = 'ExecutionCompleted';

-- PostgreSQL requiere permiso SELECT sobre las columnas del conflict_target para evaluar ON CONFLICT.
GRANT SELECT (aggregate_id, type, status) ON outbox_messages TO sandbox_worker;
