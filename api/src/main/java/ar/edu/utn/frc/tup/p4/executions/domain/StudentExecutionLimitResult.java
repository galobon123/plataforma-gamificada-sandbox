package ar.edu.utn.frc.tup.p4.executions.domain;

/**
 * Resultado de la verificación del tope de entregas simultáneas en vuelo por alumno.
 *
 * @param underLimit si el alumno todavía no alcanzó su tope en vuelo
 * @param inFlight cantidad de entregas distintas en vuelo (pares attempt_id, source_sha
 *                 con jobs PENDING, DISPATCHED o RUNNING y no dry-run)
 * @param limit tope configurado de entregas simultáneas
 */
public record StudentExecutionLimitResult(boolean underLimit, long inFlight, int limit) {

    /**
     * @return true si el alumno no alcanzó su tope
     */
    public boolean isUnderLimit() {
        return underLimit;
    }
}
