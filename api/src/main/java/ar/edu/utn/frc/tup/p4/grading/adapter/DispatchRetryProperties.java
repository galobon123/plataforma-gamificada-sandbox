package ar.edu.utn.frc.tup.p4.grading.adapter;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Attempt cap and backoff for a transient dispatch of a PENDING job (issues #422 and #438),
 * counted and paced apart from the downloads ({@code app.github}).
 *
 * <p>The backoff defaults target outages of minutes, not seconds: a GitHub or Jenkins
 * outage or a rate limit window usually lasts longer than the 1 s / 2 s / 4 s of the
 * download backoff, and giving up sends the job to INFRA_FAILED. With 30 s initial, x2 and
 * 3 retries the job waits 30 s, 60 s and 120 s (3.5 minutes in all); the 5 minute ceiling
 * bounds any single wait if the cap is raised.
 *
 * @param maxAttempts retries tolerated after a failed dispatch, so the job is
 *        dispatched at most this many times plus the first try
 * @param backoffInitialMs delay of the first retry, in milliseconds
 * @param backoffMultiplier growth factor between retries (at least 1)
 * @param backoffMaxMs ceiling for any single retry, in milliseconds
 */
@ConfigurationProperties(prefix = "app.grading.dispatch")
public record DispatchRetryProperties(
        @DefaultValue("3") int maxAttempts,
        @DefaultValue("30000") long backoffInitialMs,
        @DefaultValue("2") double backoffMultiplier,
        @DefaultValue("300000") long backoffMaxMs) {

    /** Rejects a cap below one and an incoherent backoff. */
    public DispatchRetryProperties {
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException(
                    "app.grading.dispatch.max-attempts must be at least 1, got " + maxAttempts);
        }
        if (backoffInitialMs < 0) {
            throw new IllegalArgumentException(
                    "app.grading.dispatch.backoff-initial-ms must not be negative, got " + backoffInitialMs);
        }
        if (backoffMaxMs < backoffInitialMs) {
            throw new IllegalArgumentException(
                    "app.grading.dispatch.backoff-max-ms must not be below the initial backoff");
        }
        if (Double.isNaN(backoffMultiplier) || backoffMultiplier < 1) {
            throw new IllegalArgumentException(
                    "app.grading.dispatch.backoff-multiplier must be at least 1, got " + backoffMultiplier);
        }
    }
}
