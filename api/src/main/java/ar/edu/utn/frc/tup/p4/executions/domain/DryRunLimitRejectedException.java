package ar.edu.utn.frc.tup.p4.executions.domain;

import java.time.Instant;
import java.util.Objects;

/**
 * Signals that challenge limits rejected a dry-run before it was persisted.
 * The HTTP adapter maps this domain outcome in HU-9.4-T2.
 */
public final class DryRunLimitRejectedException extends RuntimeException {

    /** Serialization version identifier. */
    private static final long serialVersionUID = 1L;

    /** Stable reason for the rejection. */
    private final DryRunRejectionCode rejectionCode;

    /** Earliest instant suggested for a retry. */
    private final Instant retryAfter;

    /**
     * @param decision rejected limit decision
     */
    public DryRunLimitRejectedException(final DryRunLimitDecision decision) {
        super(messageOf(decision));
        this.rejectionCode = decision.rejectionCode();
        this.retryAfter = decision.retryAfter();
    }

    /**
     * @return stable rejection code
     */
    public DryRunRejectionCode getRejectionCode() {
        return rejectionCode;
    }

    /**
     * @return earliest instant suggested for a retry
     */
    public Instant getRetryAfter() {
        return retryAfter;
    }

    private static String messageOf(final DryRunLimitDecision decision) {
        Objects.requireNonNull(decision, "decision");
        if (decision.allowed() || decision.rejectionCode() == null || decision.retryAfter() == null) {
            throw new IllegalArgumentException("decision must be a complete rejection");
        }
        return decision.rejectionCode() + " until " + decision.retryAfter();
    }
}
