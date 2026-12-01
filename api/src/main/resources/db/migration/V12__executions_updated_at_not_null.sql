-- Revisión de Galo al PR #115: el publisher del worker trata un
-- updated_at nulo como un bug real y tira IllegalStateException, pero la
-- columna era nullable (V1) sin que nada la dejara nula en la práctica —
-- tiene DEFAULT CURRENT_TIMESTAMP al insertar y todo cambio de estado
-- relevante la pisa con now() (JdbcExecutionLifecycleRepository,
-- JdbcExecutionStatusAdapter). Si alguna vez llegara nula, la sonda
-- canaria quedaría DOWN sin poder purgar la fila (el guard del outbox no
-- drena mientras el publish tira y hace rollback). NOT NULL vuelve ese
-- caso imposible en vez de manejarlo con lógica.
ALTER TABLE executions
    ALTER COLUMN updated_at SET NOT NULL;
