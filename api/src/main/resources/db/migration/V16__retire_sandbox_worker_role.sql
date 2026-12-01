-- Retiro del rol de base de datos sandbox_worker (Fase 6).
-- El rol sandbox_worker fue introducido en V6 para el worker legacy. Al haberse
-- retirado el worker en la fase 5, el rol queda sin uso y se deshabilita.
--
-- NOTA: El rol no se elimina con DROP ROLE debido a que los roles en PostgreSQL
-- son a nivel de clúster (no por base de datos). Un DROP ROLE fallaría si el rol
-- posee permisos u objetos en otra base de datos del mismo clúster. Por ello,
-- la migración revoca de forma segura todos sus permisos en el esquema public,
-- revoca los permisos a nivel de tabla y columna otorgados en V6, V8, V10 y V11,
-- y marca el rol como NOLOGIN.
--
-- La migración es completamente idempotente y segura tanto si el rol existe
-- (creado por V6) como si no existe en el clúster.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sandbox_worker') THEN
        REVOKE ALL ON ALL TABLES IN SCHEMA public FROM sandbox_worker;
        REVOKE ALL ON executions FROM sandbox_worker;
        REVOKE ALL ON outbox_messages FROM sandbox_worker;
        REVOKE ALL ON execution_files FROM sandbox_worker;
        REVOKE USAGE ON SCHEMA public FROM sandbox_worker;
        ALTER ROLE sandbox_worker NOLOGIN;
    END IF;
END
$$;
