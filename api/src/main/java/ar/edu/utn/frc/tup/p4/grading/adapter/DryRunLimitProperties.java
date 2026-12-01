package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * Configuration properties for dry-run limits per challenge (HU-9.4-T1).
 *
 * @param maxPerWindow maximum dry-runs allowed in one window
 * @param window sliding window length
 * @param maxInFlight maximum in-flight dry-runs
 * @param inFlightRetryAfter safe retry delay when in-flight
 */
@ConfigurationProperties(prefix = "app.grading.dry-run")
public record DryRunLimitProperties(
        @DefaultValue("10") int maxPerWindow,
        @DefaultValue("PT1H") Duration window,
        @DefaultValue("1") int maxInFlight,
        @DefaultValue("PT30S") Duration inFlightRetryAfter) {

    /**
     * Validates all configured properties are strictly positive.
     */
    public DryRunLimitProperties {
        if (maxPerWindow <= 0) {
            throw new IllegalArgumentException(
                    "app.grading.dry-run.max-per-window must be positive, got " + maxPerWindow);
        }
        if (window == null || window.isNegative() || window.isZero()) {
            throw new IllegalArgumentException(
                    "app.grading.dry-run.window must be positive, got " + window);
        }
        if (maxInFlight <= 0) {
            throw new IllegalArgumentException(
                    "app.grading.dry-run.max-in-flight must be positive, got " + maxInFlight);
        }
        if (inFlightRetryAfter == null || inFlightRetryAfter.isNegative()
                || inFlightRetryAfter.isZero()) {
            throw new IllegalArgumentException(
                    "app.grading.dry-run.in-flight-retry-after must be positive, got "
                            + inFlightRetryAfter);
        }
    }

    /**
     * Converts to immutable domain configuration.
     *
     * @return domain limit config
     */
    public DryRunLimitConfig toDomainConfig() {
        return new DryRunLimitConfig(maxPerWindow, window, maxInFlight, inFlightRetryAfter);
    }
}
