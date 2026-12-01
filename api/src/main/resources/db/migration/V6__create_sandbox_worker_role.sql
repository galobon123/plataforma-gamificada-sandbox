-- Usuario de base de datos del worker (T-05-15, HU-05): mínimo privilegio.
-- El worker solo puede leer y actualizar las columnas de estado y resultado
-- de la tabla de ejecuciones; no puede insertar ni borrar filas, ni tocar
-- columnas de negocio (student_id, idempotency_key, ...), ni hacer DDL.
-- La API es la dueña del esquema (sus migraciones) y sigue como sandbox_user.

-- Los roles existen a nivel clúster (no por base de datos), por eso el bloque
-- DO lo crea de forma idempotente por si el historial de Flyway se re-ejecuta.
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sandbox_worker') THEN
        CREATE ROLE sandbox_worker LOGIN PASSWORD 'sandbox_worker_password'
            NOSUPERUSER NOCREATEDB NOCREATEROLE;
    END IF;
END
$$;

-- Acceso al esquema donde viven las tablas del sandbox.
GRANT USAGE ON SCHEMA public TO sandbox_worker;

-- Limpia y re-otorga para que la migración sea re-ejecutable de forma segura.
REVOKE ALL ON executions FROM sandbox_worker;

-- Lectura de ejecuciones: el watchdog (T-05-12) busca estancadas por
-- updated_at y las actualizaciones condicionales (T-05-16/T-05-17) verifican
-- el estado previo en el WHERE.
GRANT SELECT ON executions TO sandbox_worker;

-- Escritura SOLO en columnas de estado y resultado (T-05-15/16/17): status
-- (estado), tool_exit_code/stdout/stderr/reports (resultado y salida cruda)
-- y updated_at (el watchdog detecta estancamiento por esa marca).
-- Sin permisos sobre outbox_messages: T-10-02 agrega el INSERT en una
-- migración posterior. Sin permisos sobre execution_files: la escribe la API.
GRANT UPDATE (status, tool_exit_code, stdout, stderr, reports, updated_at)
    ON executions TO sandbox_worker;
