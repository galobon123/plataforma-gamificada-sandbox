-- Reemplaza a idx_executions_student_id (V1): el compuesto cubre las mismas
-- consultas por student_id solo (Postgres puede usar su columna líder) y
-- además soporta el filtro por status del tope de T-01-14, sin pagar dos
-- índices por cada escritura.
DROP INDEX idx_executions_student_id;
CREATE INDEX idx_executions_student_id_status ON executions(student_id, status);
