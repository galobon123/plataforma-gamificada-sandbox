package ar.edu.utn.frc.tup.p4.grading.usecase;

/**
 * Thrown when resolving an execution target
 * fails because none is active (HU-10.3-T3).
 */
public class NoPipelineTargetAvailableException extends RuntimeException {

    /** Serial version UID. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param message failure explanation
     */
    public NoPipelineTargetAvailableException(final String message) {
        super(message);
    }

    /**
     * Creates the exception with a message and cause.
     *
     * @param message failure explanation
     * @param cause underlying cause
     */
    public NoPipelineTargetAvailableException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
