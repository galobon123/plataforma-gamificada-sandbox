package ar.edu.utn.frc.tup.p4.executions.domain.port;

/**
 * Consulta si la cola de ejecuciones tiene margen segun el tope configurado.
 * Implementacion: T-05-19 (CA6).
 */
public interface QueueDepthPolicy {

    /**
     * @return true si la cantidad de ejecuciones en QUEUED no alcanzo el tope
     */
    boolean isUnderLimit();

    /**
     * @return tiempo sugerido de espera en segundos para el header Retry-After
     */
    long getRetryAfterSeconds();
}
