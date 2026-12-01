package ar.edu.utn.frc.tup.p4.executions.domain;

/**
 * What came of asking to re-run an execution (issue #555).
 */
public enum RegradeOutcome {

    /** The execution was in INTERNAL_ERROR and is queued again for a new run. */
    REGRADED,

    /** There is no execution of a real submission with that id. */
    NOT_FOUND,

    /** The execution exists but its last status is not INTERNAL_ERROR. */
    NOT_REGRADABLE,

    /** The execution is in INTERNAL_ERROR but failed due to a non-retryable cause (HU-12.1-T2). */
    NOT_REGRADABLE_NON_RETRYABLE
}
