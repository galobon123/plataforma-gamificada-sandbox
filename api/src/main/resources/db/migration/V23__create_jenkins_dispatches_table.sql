-- HU-5.6-T3: idempotencia del despacho a Jenkins, una fila por job (como github_dispatches, V14 y V15).
-- base_url y jenkins_job quedan fijos al despachar: cancel no cambia si despues cambia el destino por defecto.
-- queue_item_id lo guarda el despacho (Location del 201); build_number lo completa T13.
-- claimed_at es el lease de 5 minutos: una fila sin queue_item_id ni build_number puede reclamarse al vencer.
CREATE TABLE jenkins_dispatches (
    job_id        BIGINT PRIMARY KEY,
    base_url      VARCHAR(300) NOT NULL,
    jenkins_job   VARCHAR(60) NOT NULL,
    queue_item_id BIGINT,
    build_number  INTEGER,
    claimed_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
