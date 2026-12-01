-- T-10-02, HU-10: el worker inserta el evento ExecutionCompleted en el
-- outbox (T-10-03) en la misma transacción en la que persiste el estado
-- terminal (T-05-17). Solo INSERT: el worker crea el evento, no lo publica.
-- El marcado de published_at y el resto del ciclo del mensaje siguen en la
-- API (sandbox_user), dueña del relay. El id es UUID generado por el código
-- y status/published_at nacen con sus defaults, por eso no hacen falta
-- permisos extra: sin secuencia que usar ni columnas que actualizar.

GRANT INSERT ON outbox_messages TO sandbox_worker;
