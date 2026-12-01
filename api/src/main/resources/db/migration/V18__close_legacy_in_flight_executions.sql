-- Cierre de ejecuciones históricas del camino files[] (PR B, issue #205).
--
-- Al retirar el worker (PR A #212), cualquier ejecución del camino files[] que
-- haya quedado en QUEUED o RUNNING no tiene consumidor que la lleve a un estado
-- terminal. Esas ejecuciones siguen contando en DefaultQueueDepthPolicy (QUEUED)
-- y StudentExecutionLimitPolicy (QUEUED o RUNNING), provocando falsos QUEUE_FULL
-- o STUDENT_LIMIT_EXCEEDED en el entorno desplegado.
--
-- Las ejecuciones del camino source (HU-1.1-T3) siempre crean su grading_job en
-- la misma transacción (acceptSource). Por lo tanto, cualquier ejecución en
-- curso sin fila asociada en grading_job pertenece inequívocamente al camino
-- viejo y se pasa a INTERNAL_ERROR.
UPDATE executions e
   SET status = 'INTERNAL_ERROR', updated_at = now()
 WHERE e.status IN ('QUEUED', 'RUNNING')
   AND NOT EXISTS (SELECT 1 FROM grading_job g WHERE g.execution_id = e.id);
