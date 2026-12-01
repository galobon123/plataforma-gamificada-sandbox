package ar.edu.utn.frc.tup.p4.runner.workspace;

import java.io.IOException;

/**
 * Thrown when the copy of the student's project exceeds the allowed files or bytes.
 */
@SuppressWarnings("PMD.CommentSize")
public class OversizedProjectException extends IOException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates an exception.
     *
     * @param message description of the limit exceeded
     */
    public OversizedProjectException(String message) {
        super(message);
    }
}
