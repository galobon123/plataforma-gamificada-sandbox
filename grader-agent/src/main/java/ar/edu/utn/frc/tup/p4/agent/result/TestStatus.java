package ar.edu.utn.frc.tup.p4.agent.result;

/** State of one test method in the normalized result. */
public enum TestStatus {
    /** Every invocation passed. */
    PASSED,
    /** An assertion failed. */
    FAILED,
    /** An unexpected exception. */
    ERROR,
    /** Skipped, for example by an assumption. */
    SKIPPED
}
