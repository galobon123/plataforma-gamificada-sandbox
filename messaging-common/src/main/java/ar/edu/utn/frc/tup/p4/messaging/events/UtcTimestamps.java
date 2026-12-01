package ar.edu.utn.frc.tup.p4.messaging.events;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.format.DateTimeFormatter;

/**
 * Single validation rule for UTC timestamps shared by
 * {@link ExecutionCompletedEvent}, {@link PlatformEventEnvelope}
 * and {@link ExecutionCompletedData}.
 */
final class UtcTimestamps {

    private UtcTimestamps() {
    }

    /**
     * Validates an ISO-8601 UTC instant ending in 'Z' or, for compatibility, 'z'.
     *
     * @param candidate string to check
     * @return {@code true} if it parses as an Instant and ends in 'Z' or 'z';
     *         false ante null
     */
    static boolean isValidUtcInstant(final String candidate) {
        if (candidate == null) {
            return false;
        }
        try {
            DateTimeFormatter.ISO_INSTANT.parse(candidate, Instant::from);
            return candidate.endsWith("Z") || candidate.endsWith("z");
        } catch (DateTimeParseException ex) {
            return false;
        }
    }
}
