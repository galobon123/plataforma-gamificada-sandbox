package ar.edu.utn.frc.tup.p4.executions.domain.port;

import java.time.Instant;

/**
 * Puerto para la purga de mensajes obsoletos del outbox (issue #398).
 */
public interface OutboxCleaner {

    /**
     * Purga por lotes filas publicadas anteriores a la fecha de corte.
     *
     * @param cutoff fecha limite; se eliminan filas con published_at &lt; cutoff
     * @param batchSize cantidad maxima de filas a eliminar por lote
     * @return cantidad de filas eliminadas
     */
    int purgePublishedBefore(Instant cutoff, int batchSize);
}
