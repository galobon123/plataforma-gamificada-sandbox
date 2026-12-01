package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import java.io.IOException;

/**
 * Signals that the result body ended before the declared Content-Length or
 * the read failed (HU-3.1-T5).
 */
public final class ResultBodyIncompleteException extends RuntimeException {

    /** Serialization version identifier. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param cause the read failure, or null when the body was simply short
     */
    public ResultBodyIncompleteException(final IOException cause) {
        super("The result body is incomplete", cause);
    }
}
