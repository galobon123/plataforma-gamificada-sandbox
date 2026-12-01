package ar.edu.utn.frc.tup.p4.security.agent.oidc;

/**
 * Security exception thrown when a token is malformed, has an invalid signature,
 * or fails claim requirements (HTTP 401 Unauthorized).
 */
public class InvalidTokenException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message the detail message
     */
    public InvalidTokenException(final String message) {
        super(message);
    }

    /**
     * @param message the detail message
     * @param cause the underlying root cause
     */
    public InvalidTokenException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
