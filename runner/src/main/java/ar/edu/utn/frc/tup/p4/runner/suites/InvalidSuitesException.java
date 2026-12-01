package ar.edu.utn.frc.tup.p4.runner.suites;

import java.io.IOException;

/**
 * {@code suites.json} is not a file the runner accepts. The message says what is wrong and where, so the agent that
 * wrote the file can be fixed; the runner ends with an error because the run cannot be trusted to grade the right tests.
 */
@SuppressWarnings("PMD.CommentSize")
public class InvalidSuitesException extends IOException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what is wrong and where
     */
    public InvalidSuitesException(String message) {
        super(message);
    }

    /**
     * Creates the exception keeping the failure that caused it.
     *
     * @param message what is wrong and where
     * @param cause   the failure behind it
     */
    public InvalidSuitesException(String message, Throwable cause) {
        super(message, cause);
    }
}
