package ar.edu.utn.frc.tup.p4.executions.domain;

import java.util.Objects;
import java.util.Optional;

/**
 * Technical cause of an infrastructure or configuration failure (HU-12.1-T2).
 * Tells apart unretryable configuration errors from transient platform failures.
 */
public enum FailureCause {

    /** The grading.yml or draft config syntax or content is invalid; not retryable. */
    INVALID_GRADING_CONFIG("invalid_grading_config", false),

    /** A tarball download failed due to transient issues or retries exhausted; retryable. */
    DOWNLOAD_FAILED("download_failed", true),

    /** A tarball download was permanently rejected (e.g. repo not found, forbidden); not retryable. */
    DOWNLOAD_REJECTED("download_rejected", false),

    /** The dispatched job was never claimed by a worker within the deadline; retryable. */
    NOT_CLAIMED("not_claimed", true),

    /** The job timed out while running in the CI runner; retryable. */
    RUN_TIMED_OUT("run_timed_out", true);

    /** The snake_case code exposed on the wire and stored in the database. */
    private final String wireCode;

    /** Whether the failure may be resolved by regrading or retrying. */
    private final boolean retryable;

    FailureCause(final String code, final boolean isRetryable) {
        this.wireCode = Objects.requireNonNull(code, "wireCode");
        this.retryable = isRetryable;
    }

    /**
     * @return the snake_case code exposed on the wire and stored in the database
     */
    public String wireValue() {
        return wireCode;
    }

    /**
     * @return whether the failure may be resolved by regrading or retrying
     */
    public boolean isRetryable() {
        return retryable;
    }

    /**
     * @param wire the wire code to match
     * @return the matching enum, or empty if unknown or null
     */
    public static Optional<FailureCause> fromWire(final String wire) {
        if (wire == null || wire.isBlank()) {
            return Optional.empty();
        }
        for (final FailureCause cause : values()) {
            if (cause.wireCode.equalsIgnoreCase(wire.trim())) {
                return Optional.of(cause);
            }
        }
        return Optional.empty();
    }
}
