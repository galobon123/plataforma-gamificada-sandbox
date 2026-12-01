package ar.edu.utn.frc.tup.p4.grading.usecase;

import java.time.Duration;
import java.util.Objects;

/**
 * What the coordinator does with a PENDING job that has no pipeline target (#545):
 * it parks the job for {@code backoff} without spending an attempt, and once the job
 * is older than {@code maxAge} it ends INFRA_FAILED.
 *
 * @param backoff how long a job with no target stays parked between checks
 * @param maxAge how long a job may wait for a target before it is failed
 */
public record NoTargetPolicy(Duration backoff, Duration maxAge) {

    /** One minute between checks, one hour of patience. */
    public static final NoTargetPolicy DEFAULT = new NoTargetPolicy(Duration.ofMinutes(1), Duration.ofHours(1));

    /** Rejects a missing or non-positive duration. */
    public NoTargetPolicy {
        Objects.requireNonNull(backoff, "backoff");
        Objects.requireNonNull(maxAge, "maxAge");
        if (backoff.isNegative() || backoff.isZero()) {
            throw new IllegalArgumentException("backoff must be positive, got " + backoff);
        }
        if (maxAge.isNegative() || maxAge.isZero()) {
            throw new IllegalArgumentException("maxAge must be positive, got " + maxAge);
        }
    }
}
