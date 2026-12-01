package ar.edu.utn.frc.tup.p4.runner.result;

/**
 * Outcome of one invocation of a test method.
 */
public enum InvocationStatus {
    /** The invocation passed. */
    PASSED,
    /** An assertion failed. */
    FAILED,
    /** An unexpected exception was thrown. */
    ERROR,
    /** The invocation was skipped, for example by a failed assumption. */
    SKIPPED
}
