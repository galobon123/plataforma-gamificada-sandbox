package ar.edu.utn.frc.tup.p4.executions.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Outcome of evaluating limits for a dry-run challenge (HU-9.4-T1).
 *
 * @param allowed whether the dry-run may be accepted
 * @param rejectionCode the rejection reason when not allowed
 * @param retryAfter the earliest safe retry instant when not allowed
 */
public record DryRunLimitDecision(boolean allowed,
                                  DryRunRejectionCode rejectionCode,
                                  Instant retryAfter) {

    /**
     * @return an allowed decision
     */
    public static DryRunLimitDecision allow() {
        return new DryRunLimitDecision(true, null, null);
    }

    /**
     * @param retryAfter earliest instant to retry
     * @return a rate-limited decision
     */
    public static DryRunLimitDecision rateLimited(final Instant retryAfter) {
        Objects.requireNonNull(retryAfter, "retryAfter");
        return new DryRunLimitDecision(false, DryRunRejectionCode.DRY_RUN_RATE_LIMITED, retryAfter);
    }

    /**
     * @param retryAfter earliest safe instant to retry
     * @return an in-progress decision
     */
    public static DryRunLimitDecision inProgress(final Instant retryAfter) {
        Objects.requireNonNull(retryAfter, "retryAfter");
        return new DryRunLimitDecision(false, DryRunRejectionCode.DRY_RUN_IN_PROGRESS, retryAfter);
    }
}
