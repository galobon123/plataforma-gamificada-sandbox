-- Retiro del rol de base de datos sandbox_correccion (issue #220).
-- V13 creó el rol para el módulo de corrección como servicio aparte, con
-- permisos por columna sobre grading_job. Ese módulo se fusionó en la api
-- (sandbox-service): las rutas del agente usan el DataSource de la api y el
-- rol queda sin uso. V13 no se edita (Flyway valida su checksum).
--
-- Mismo criterio que V16 con sandbox_worker: los roles son del clúster, así
-- que el rol no se elimina (fallaría si tiene permisos u objetos en otra base
-- del mismo clúster). Se le revocan los permisos que le dio V13 (REVOKE ALL
-- sobre la tabla también revoca los permisos por columna) y se le quita el
-- login. Idempotente: no hace nada si el rol no existe.

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'sandbox_correccion') THEN
        REVOKE ALL ON grading_job FROM sandbox_correccion;
        REVOKE USAGE ON SCHEMA public FROM sandbox_correccion;
        ALTER ROLE sandbox_correccion NOLOGIN;
    END IF;
END
$$;
