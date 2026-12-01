package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.usecase.NoTargetPolicy;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Patience for a PENDING job with no pipeline target available (#545): it is parked
 * between checks, and past the maximum age it ends INFRA_FAILED.
 *
 * @param backoffMs how long a job with no target stays parked, in milliseconds
 * @param maxAgeMs how long a job may wait for a target before it fails, in milliseconds
 */
@ConfigurationProperties(prefix = "app.grading.no-target")
public record NoTargetProperties(
        @DefaultValue("60000") long backoffMs,
        @DefaultValue("3600000") long maxAgeMs) {

    /** Rejects a non-positive duration. */
    public NoTargetProperties {
        if (backoffMs <= 0) {
            throw new IllegalArgumentException(
                    "app.grading.no-target.backoff-ms must be positive, got " + backoffMs);
        }
        if (maxAgeMs <= 0) {
            throw new IllegalArgumentException(
                    "app.grading.no-target.max-age-ms must be positive, got " + maxAgeMs);
        }
    }

    /** @return the policy the PENDING step applies */
    public NoTargetPolicy toPolicy() {
        return new NoTargetPolicy(Duration.ofMillis(backoffMs), Duration.ofMillis(maxAgeMs));
    }
}
