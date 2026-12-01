-- HU-12.1-T2: Informar configuracion de correccion invalida como causa no reintentable
ALTER TABLE grading_job ADD COLUMN failure_cause VARCHAR(50);
