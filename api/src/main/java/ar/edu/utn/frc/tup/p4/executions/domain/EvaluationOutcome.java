package ar.edu.utn.frc.tup.p4.executions.domain;

import java.util.Optional;

/**
 * Outcome of an evaluation (HU-12.2-T3, D51): tells a technical failure apart from an academic result
 * without adding a pending state. It is not a verdict: pass or fail is decided by the Motor (D33).
 */
public enum EvaluationOutcome {

    /** The run has a score, whatever the terminal status (COMPLETED, TIMEOUT or MEMORY_LIMIT). */
    GRADED,

    /** Reserved for a tool that reports it explicitly; the current flow never derives it. */
    NOT_APPLICABLE,

    /** Platform failure, always with INTERNAL_ERROR; it carries a failure { code, cause, retryable }. */
    ERROR;

    /**
     * @param status terminal or in-flight status of the run
     * @param scored whether the run has a score { earned, max }
     * @return the outcome, or empty while the run is in flight or when it ended without a score and without failing
     */
    public static Optional<EvaluationOutcome> of(final ExecutionStatus status, final boolean scored) {
        return of(status, scored, null);
    }

    /**
     * @param status terminal or in-flight status of the run
     * @param scored whether the run has a score { earned, max }
     * @param explicitOutcome explicit outcome reported by a tool or agent, if any
     * @return the outcome, or empty while the run is in flight or when it ended without a score and without failing
     */
    public static Optional<EvaluationOutcome> of(final ExecutionStatus status, final boolean scored,
                                                 final String explicitOutcome) {
        if (status == ExecutionStatus.INTERNAL_ERROR) {
            return Optional.of(ERROR);
        }
        if (explicitOutcome != null && !explicitOutcome.isBlank()) {
            for (final EvaluationOutcome outcome : values()) {
                if (outcome.name().equalsIgnoreCase(explicitOutcome.trim())) {
                    return Optional.of(outcome);
                }
            }
        }
        return status.isTerminal() && scored ? Optional.of(GRADED) : Optional.empty();
    }
}
