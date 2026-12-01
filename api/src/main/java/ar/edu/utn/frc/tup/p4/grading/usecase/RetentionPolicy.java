package ar.edu.utn.frc.tup.p4.grading.usecase;

import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Retention window for terminal grading jobs (HU-1.2-T6): from the instant a
 * job became final, its row and tarballs are kept for a fixed window and
 * become purgeable after it. Pure policy: the sweep calls it once per
 * terminal job it backfills.
 */
public final class RetentionPolicy {

    /** How long a terminal job is kept after its anchor. */
    private final Duration retention;

    /**
     * @param retentionDuration how long a terminal job is kept after its anchor
     */
    public RetentionPolicy(final Duration retentionDuration) {
        this.retention = Objects.requireNonNull(retentionDuration, "retentionDuration");
        if (retention.isNegative() || retention.isZero()) {
            throw new IllegalArgumentException("retentionDuration must be positive");
        }
    }

    /**
     * @param anchor instant the job reached its terminal state
     * @return the instant from which the row and its tarballs become purgeable
     */
    public Instant retentionUntil(final Instant anchor) {
        return Objects.requireNonNull(anchor, "anchor").plus(retention);
    }
}
