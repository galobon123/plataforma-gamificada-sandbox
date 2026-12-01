package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Thrown when attempting to assign a target that is inactive or not found
 * (HU-10.3-T3).
 */
public class TargetNotAssignableException extends RuntimeException {

    /** Serial version UID. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param message failure description
     */
    public TargetNotAssignableException(final String message) {
        super(message);
    }
}
