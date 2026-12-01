package ar.edu.utn.frc.tup.p4.executions.adapter;

import java.time.Duration;
import java.util.Objects;

/**
 * Espera exponencial entre reintentos de una fila de outbox que falló de forma
 * transitoria (issue #563): {@code initial * 2^(n-1)} con un tope {@code max}.
 */
final class OutboxRetryBackoff {

    /** Espera tras el primer fallo transitorio. */
    private final Duration initialDelay;

    /** Tope de la espera entre reintentos. */
    private final Duration maxDelay;

    /**
     * @param initial espera tras el primer fallo transitorio
     * @param max tope de la espera, no menor que {@code initial}
     */
    OutboxRetryBackoff(final Duration initial, final Duration max) {
        Objects.requireNonNull(initial, "initial");
        Objects.requireNonNull(max, "max");
        if (initial.isZero() || initial.isNegative()) {
            throw new IllegalArgumentException("app.outbox.relay.retry-initial-delay-ms must be positive");
        }
        if (max.compareTo(initial) < 0) {
            throw new IllegalArgumentException(
                    "app.outbox.relay.retry-max-delay-ms must not be lower than retry-initial-delay-ms");
        }
        this.initialDelay = initial;
        this.maxDelay = max;
    }

    /**
     * @param consecutiveFailures cantidad de fallos transitorios seguidos, contando el actual
     * @return la espera antes del próximo intento, nunca mayor que el tope
     */
    Duration delayFor(final int consecutiveFailures) {
        final int shift = Math.max(consecutiveFailures, 1) - 1;
        final long initialMs = initialDelay.toMillis();
        final long maxMs = maxDelay.toMillis();
        if (shift >= Long.SIZE - 1 || initialMs > (maxMs >> shift)) {
            return maxDelay;
        }
        return Duration.ofMillis(initialMs << shift);
    }
}
