package ar.edu.utn.frc.tup.p4.executions.domain.port;

import java.time.Instant;
import java.util.UUID;

/**
 * Puerto del re-drive operativo de filas de outbox en cuarentena (issue #563): las devuelve
 * a {@code PENDING} con el contador de intentos en cero para que el relay las vuelva a tomar.
 */
public interface OutboxRedrive {

    /**
     * Devuelve a {@code PENDING} una fila en cuarentena.
     *
     * @param id identificador de la fila de outbox
     * @return {@code true} si la fila estaba en cuarentena y se reseteó; {@code false} si no
     *         existe o está en otro estado
     */
    boolean redriveById(UUID id);

    /**
     * Devuelve a {@code PENDING} las filas puestas en cuarentena dentro de una ventana.
     *
     * @param from inicio de la ventana, inclusivo, sobre {@code quarantined_at}
     * @param toExclusive fin de la ventana, exclusivo; debe ser posterior a {@code from}
     * @return cantidad de filas reseteadas
     */
    int redriveQuarantinedBetween(Instant from, Instant toExclusive);
}
