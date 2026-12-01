package ar.edu.utn.frc.tup.p4.grading.domain.port;

/**
 * GitHub will never serve the tarball as requested; retrying will not help.
 */
public class PermanentDownloadException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param message the failure description
     */
    public PermanentDownloadException(final String message) {
        super(message);
    }

    /**
     * Creates the exception with a message and a cause.
     *
     * @param message the failure description
     * @param cause the underlying failure
     */
    public PermanentDownloadException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
