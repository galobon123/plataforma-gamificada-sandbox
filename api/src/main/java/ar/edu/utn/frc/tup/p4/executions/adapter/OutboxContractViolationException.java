package ar.edu.utn.frc.tup.p4.executions.adapter;

/**
 * Fila de outbox que nunca se va a poder publicar tal como está: payload no
 * deserializable o sin los datos mínimos del evento (issue #563). A diferencia de
 * un fallo transitorio del broker o de la red, reintentar no la arregla, así que es
 * lo único que cuenta para la cuarentena.
 */
final class OutboxContractViolationException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message qué parte del contrato incumple la fila
     */
    OutboxContractViolationException(final String message) {
        super(message);
    }

    /**
     * @param message qué parte del contrato incumple la fila
     * @param cause error de parseo o construcción que lo originó
     */
    OutboxContractViolationException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
