package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Signals a transition the state machine does not allow (HU-2.1-T2, CA2):
 * the job either sits in a terminal state or the edge is missing from the
 * table of the spec, so nothing was mutated.
 */
public final class IllegalJobStateException extends RuntimeException {

    /** Serialization version identifier. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception. The message must never include the result JSON.
     *
     * @param message description of the rejected transition
     */
    public IllegalJobStateException(final String message) {
        super(message);
    }
}
