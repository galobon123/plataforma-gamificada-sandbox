package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Thrown when attempting to modify a target assignment that is locked
 * by real submissions (HU-10.3-T3).
 */
public class AssignmentLockedException extends RuntimeException {

    /** Serial version UID. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param message failure description
     */
    public AssignmentLockedException(final String message) {
        super(message);
    }
}
