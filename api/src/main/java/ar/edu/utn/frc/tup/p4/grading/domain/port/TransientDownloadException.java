package ar.edu.utn.frc.tup.p4.grading.domain.port;

/**
 * GitHub could not serve the tarball now; the caller may retry (HU-1.2-T4).
 * Keeps the HTTP status and the optional server-suggested wait so the
 * coordinator can schedule the backoff.
 */
public class TransientDownloadException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The HTTP status of the failed response, zero when there was no response. */
    private final int httpStatusCode;

    /** The server-suggested wait in seconds, null when absent. */
    private final Long retryAfterSeconds;

    /**
     * Creates the exception with a message.
     *
     * @param message the failure description
     */
    public TransientDownloadException(final String message) {
        this(message, 0, null);
    }

    /**
     * Creates the exception with a message and a cause.
     *
     * @param message the failure description
     * @param cause the underlying failure
     */
    public TransientDownloadException(final String message, final Throwable cause) {
        super(message, cause);
        this.httpStatusCode = 0;
        this.retryAfterSeconds = null;
    }

    /**
     * Creates the exception with the response metadata (HU-1.2-T4).
     *
     * @param message the failure description
     * @param statusCode the HTTP status of the failed response, or zero
     * @param waitSeconds the server-suggested wait, or null
     */
    public TransientDownloadException(final String message, final int statusCode,
            final Long waitSeconds) {
        super(message);
        this.httpStatusCode = statusCode;
        this.retryAfterSeconds = waitSeconds;
    }

    /**
     * @return the HTTP status of the failed response, or zero when absent
     */
    public int getHttpStatusCode() {
        return httpStatusCode;
    }

    /**
     * @return the server-suggested wait in seconds, or null when absent
     */
    public Long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
