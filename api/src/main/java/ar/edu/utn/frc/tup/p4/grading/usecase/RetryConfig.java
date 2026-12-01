package ar.edu.utn.frc.tup.p4.grading.usecase;

import java.time.Duration;
import java.util.Objects;

/**
 * Backoff settings for transient failures (HU-1.2-T4).
 * @param maxAttempts retries tolerated before giving up, so the job is
 *        attempted at most this many times plus the first try
 * @param initialDelay delay of the first retry
 * @param maxDelay ceiling for any single wait
 * @param multiplier growth factor between attempts
 */
public record RetryConfig(int maxAttempts, Duration initialDelay, Duration maxDelay,
        double multiplier) {

    /** Lowest multiplier that still grows the wait. */
    private static final double MIN_MULTIPLIER = 1.0;

    /** Rejects settings that cannot produce a growing wait. */
    public RetryConfig {
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException("maxAttempts must be at least 1");
        }
        Objects.requireNonNull(initialDelay, "initialDelay");
        Objects.requireNonNull(maxDelay, "maxDelay");
        if (initialDelay.isNegative()) {
            throw new IllegalArgumentException("initialDelay must not be negative");
        }
        if (maxDelay.isNegative()) {
            throw new IllegalArgumentException("maxDelay must not be negative");
        }
        if (initialDelay.compareTo(maxDelay) > 0) {
            throw new IllegalArgumentException("initialDelay must not exceed maxDelay");
        }
        if (Double.isNaN(multiplier) || multiplier < MIN_MULTIPLIER) {
            throw new IllegalArgumentException("multiplier must be at least 1");
        }
    }
}
