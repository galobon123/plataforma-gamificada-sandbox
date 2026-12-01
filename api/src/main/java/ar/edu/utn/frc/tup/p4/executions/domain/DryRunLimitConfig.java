package ar.edu.utn.frc.tup.p4.executions.domain;

import java.time.Duration;
import java.util.Objects;

/**
 * Domain configuration parameters for dry-run limits (HU-9.4-T1).
 *
 * @param maxPerWindow maximum dry-runs allowed per window
 * @param window sliding window duration
 * @param maxInFlight maximum concurrent in-flight dry-runs
 * @param inFlightRetryAfter safe retry duration when in-flight
 */
public record DryRunLimitConfig(int maxPerWindow,
                                Duration window,
                                int maxInFlight,
                                Duration inFlightRetryAfter) {

    /**
     * Validates all parameters are strictly positive.
     */
    public DryRunLimitConfig {
        if (maxPerWindow <= 0) {
            throw new IllegalArgumentException("maxPerWindow must be positive");
        }
        Objects.requireNonNull(window, "window");
        if (window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException("window must be positive");
        }
        if (maxInFlight <= 0) {
            throw new IllegalArgumentException("maxInFlight must be positive");
        }
        Objects.requireNonNull(inFlightRetryAfter, "inFlightRetryAfter");
        if (inFlightRetryAfter.isNegative() || inFlightRetryAfter.isZero()) {
            throw new IllegalArgumentException("inFlightRetryAfter must be positive");
        }
    }
}
