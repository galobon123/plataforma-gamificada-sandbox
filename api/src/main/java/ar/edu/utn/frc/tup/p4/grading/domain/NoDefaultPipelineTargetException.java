package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Thrown when a challenge has no assigned target and the platform has no
 * active default pipeline target configured (HU-10.3-T2).
 */
public class NoDefaultPipelineTargetException extends RuntimeException {

    /** Serial version UID. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param message failure description
     */
    public NoDefaultPipelineTargetException(final String message) {
        super(message);
    }

    /**
     * Creates the exception with a message and its cause.
     *
     * @param message failure description
     * @param cause underlying cause
     */
    public NoDefaultPipelineTargetException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
