package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

/**
 * Thrown when a per-job token is malformed, forged or expired.
 */
public class InvalidJobTokenException extends RuntimeException {

    /** Serialization id. */
    private static final long serialVersionUID = 1L;

    /**
     * @param message reason, never containing the token
     */
    public InvalidJobTokenException(final String message) {
        super(message);
    }

    /**
     * @param message reason, never containing the token
     * @param cause underlying error
     */
    public InvalidJobTokenException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
