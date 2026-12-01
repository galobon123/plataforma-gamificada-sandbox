package ar.edu.utn.frc.tup.p4.grading.domain.port;

/**
 * The CI rejected the job for good; retrying will not help.
 */
public class PermanentDispatchException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param message the failure description
     */
    public PermanentDispatchException(final String message) {
        super(message);
    }

    /**
     * Creates the exception with a message and a cause.
     *
     * @param message the failure description
     * @param cause the underlying failure
     */
    public PermanentDispatchException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
