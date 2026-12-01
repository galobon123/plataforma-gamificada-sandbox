-- Lectura de execution_files para sandbox_worker (T-05-15 bis, prerequisito
-- de T-05-03/T-05-16/T-05-17): el worker recibe el WorkEnvelope sin el
-- bundle (solo executionId y profileId, 05-worker.md §2), así que necesita
-- recuperarlo de la base para empaquetarlo para el ejecutor (T-05-03).

-- Limpia y re-otorga para que la migración sea re-ejecutable de forma segura
-- (mismo criterio que V6).
REVOKE ALL ON execution_files FROM sandbox_worker;

-- Solo SELECT: el bundle lo escribe la API en el mismo request que crea la
-- ejecución (#1778); el worker nunca inserta, actualiza ni borra archivos.
GRANT SELECT ON execution_files TO sandbox_worker;
