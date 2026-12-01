-- HU-1.2-T6 (revisión del PR #229): el barrido de retención filtra por
-- retention_until y por tarballs presentes, así que un índice sobre la columna
-- evita el full scan de la tabla histórica en cada ciclo.
--
-- PARCIAL a propósito (mismo criterio que V13, que indexa state con job_id):
-- solo importan las filas que todavía guardan material — source_tarball o
-- tests_tarball no nulos — porque esa es la primera condición del purge. Una
-- fila purgada, o que nunca tuvo tarballs, no vuelve a matchear.
--
-- El dueño del esquema es sandbox_user (la api), así que el índice se crea con
-- los permisos de siempre, sin GRANT adicional. V13 no se edita (Flyway valida
-- su checksum).
CREATE INDEX idx_grading_job_retention_until ON grading_job (retention_until)
    WHERE source_tarball IS NOT NULL OR tests_tarball IS NOT NULL;