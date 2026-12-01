package ar.edu.utn.frc.tup.p4.grading.adapter;

import java.time.Duration;
import java.util.Objects;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Strongly typed retention settings for the terminal grading job sweep
 * and outbox messages purge (HU-1.2-T6, issue #398).
 *
 * @param enabled retention sweep active flag
 * @param duration how long a terminal job is kept after its anchor
 * @param outboxDuration how long a published outbox message is kept after published_at
 * @param fixedDelayMs delay between sweeps (ms)
 * @param batchSize rows stamped and purged per sweep
 */
@ConfigurationProperties(prefix = "app.retention")
public record RetentionProperties(
        @DefaultValue("false") boolean enabled,
        @DefaultValue("7d") Duration duration,
        @DefaultValue("30d") Duration outboxDuration,
        @DefaultValue("3600000") long fixedDelayMs,
        @DefaultValue("100") int batchSize) {

    /** Smallest allowed batch size. */
    private static final int MIN_BATCH_SIZE = 1;

    /** Suffix used in validation messages. */
    private static final String GOT = ", got ";

    /**
     * Compact constructor validating the window, the delay and the batch size.
     */
    public RetentionProperties {
        Objects.requireNonNull(duration, "duration");
        Objects.requireNonNull(outboxDuration, "outboxDuration");
        if (duration.isNegative() || duration.isZero()) {
            throw new IllegalArgumentException(
                    "app.retention.duration must be positive" + GOT + duration);
        }
        if (outboxDuration.isNegative() || outboxDuration.isZero()) {
            throw new IllegalArgumentException(
                    "app.retention.outbox-duration must be positive" + GOT + outboxDuration);
        }
        if (fixedDelayMs <= 0) {
            throw new IllegalArgumentException(
                    "app.retention.fixed-delay-ms must be positive" + GOT + fixedDelayMs);
        }
        if (batchSize < MIN_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "app.retention.batch-size must be at least " + MIN_BATCH_SIZE + GOT + batchSize);
        }
    }
}
