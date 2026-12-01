package ar.edu.utn.frc.tup.p4.executions.domain;

/**
 * Los seis estados técnicos de una ejecución. Ninguno es un veredicto de negocio.
 */
public enum ExecutionStatus {

    /** Encolada, todavía no empezó a correr. */
    QUEUED,

    /** El worker la está corriendo. */
    RUNNING,

    /** La herramienta del perfil terminó. */
    COMPLETED,

    /** Se agotó el tiempo máximo de ejecución. */
    TIMEOUT,

    /** Se agotó el límite de memoria del contenedor. */
    MEMORY_LIMIT,

    /** Falla interna del sandbox, ajena a la entrega del alumno. */
    INTERNAL_ERROR;

    /**
     * @return {@code true} si el estado ya no puede cambiar (T-09-08: la
     *         sonda canaria solo espera desenlaces terminales)
     */
    public boolean isTerminal() {
        return this != QUEUED && this != RUNNING;
    }
}
