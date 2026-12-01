package ar.edu.utn.frc.tup.p4.grading.usecase;

import java.time.Duration;
import java.util.Objects;

/**
 * Backoff for transient failures (HU-1.2-T4): waits grow by the multiplier
 * over the attempts already done, honor the server Retry-After, cap every
 * wait and give up when the max attempts run out. Pure policy: the PENDING
 * step calls it once per round for each claimed job.
 */
public final class RetryPolicy {

    /** The backoff settings for the downloads. */
    private final RetryConfig config;

    /**
     * @param retryConfig the backoff settings
     */
    public RetryPolicy(final RetryConfig retryConfig) {
        this.config = Objects.requireNonNull(retryConfig, "retryConfig");
    }

    /**
     * Decides the next move after the failed attempts.
     *
     * @param attemptsSoFar how many attempts already failed
     * @param retryAfterSeconds the server-suggested wait, or null
     * @return a wait to retry, or a give up when the attempts ran out
     */
    public RetryOutcome next(final int attemptsSoFar, final Long retryAfterSeconds) {
        if (attemptsSoFar < 0) {
            throw new IllegalArgumentException("attemptsSoFar must not be negative");
        }
        if (attemptsSoFar >= config.maxAttempts()) {
            return new RetryOutcome.GiveUp("max attempts reached: " + config.maxAttempts());
        }
        final Duration delay = retryAfterSeconds != null
                ? Duration.ofSeconds(retryAfterSeconds)
                : grow(attemptsSoFar);
        return new RetryOutcome.Wait(cap(delay));
    }

    /**
     * @param attemptsSoFar the attempts already done
     * @return the exponential delay in milliseconds
     */
    private Duration grow(final int attemptsSoFar) {
        final double grown = config.initialDelay().toMillis()
                * Math.pow(config.multiplier(), attemptsSoFar);
        return Duration.ofMillis((long) Math.min(grown, Long.MAX_VALUE));
    }

    /**
     * @param delay the candidate delay
     * @return the delay, at most the configured ceiling
     */
    private Duration cap(final Duration delay) {
        return delay.compareTo(config.maxDelay()) > 0 ? config.maxDelay() : delay;
    }
}
