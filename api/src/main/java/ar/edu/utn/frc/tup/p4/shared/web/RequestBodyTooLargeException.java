package ar.edu.utn.frc.tup.p4.shared.web;

import java.io.IOException;

/**
 * A request body went past {@code app.api.max-request-body-bytes} while it
 * was being read (issue #326).
 */
public class RequestBodyTooLargeException extends IOException {

    private static final long serialVersionUID = 1L;

    /** Largest accepted body, in bytes. */
    private final long maxBytes;

    /**
     * @param max largest accepted body, in bytes
     */
    public RequestBodyTooLargeException(final long max) {
        super("The request body exceeds " + max + " bytes.");
        this.maxBytes = max;
    }

    /**
     * @return largest accepted body, in bytes
     */
    public long getMaxBytes() {
        return maxBytes;
    }
}
