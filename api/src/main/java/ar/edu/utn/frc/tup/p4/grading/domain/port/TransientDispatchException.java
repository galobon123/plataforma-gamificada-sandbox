package ar.edu.utn.frc.tup.p4.grading.domain.port;

/**
 * The CI could not take the job now; the caller may retry.
 */
public class TransientDispatchException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Server-suggested wait in seconds, or null when unknown. */
    private final Long retryAfterSeconds;

    /**
     * Creates the exception with a message.
     *
     * @param message the failure description
     */
    public TransientDispatchException(final String message) {
        super(message);
        this.retryAfterSeconds = null;
    }

    /**
     * Creates the exception with a message and a suggested wait.
     *
     * @param message the failure description
     * @param seconds server-suggested wait in seconds, or null
     */
    public TransientDispatchException(final String message, final Long seconds) {
        super(message);
        this.retryAfterSeconds = seconds;
    }

    /**
     * Creates the exception with a message and a cause.
     *
     * @param message the failure description
     * @param cause the underlying failure
     */
    public TransientDispatchException(final String message, final Throwable cause) {
        super(message, cause);
        this.retryAfterSeconds = null;
    }

    /**
     * Creates the exception with a message, a suggested wait and a cause.
     *
     * @param message the failure description
     * @param seconds server-suggested wait in seconds, or null
     * @param cause the underlying failure
     */
    public TransientDispatchException(final String message, final Long seconds, final Throwable cause) {
        super(message, cause);
        this.retryAfterSeconds = seconds;
    }

    /**
     * @return server-suggested wait in seconds, or null when unknown
     */
    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
