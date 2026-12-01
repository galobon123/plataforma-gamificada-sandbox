package ar.edu.utn.frc.tup.p4.grading.domain.port;

/**
 * The tarball exceeds the configured size limit; retrying will not help.
 */
public class TarballTooLargeDownloadException extends PermanentDownloadException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param message the failure description
     */
    public TarballTooLargeDownloadException(final String message) {
        super(message);
    }

    /**
     * Creates the exception with a message and a cause.
     *
     * @param message the failure description
     * @param cause the underlying failure
     */
    public TarballTooLargeDownloadException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
