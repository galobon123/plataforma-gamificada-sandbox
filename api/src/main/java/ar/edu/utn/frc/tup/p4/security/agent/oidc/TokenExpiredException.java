package ar.edu.utn.frc.tup.p4.security.agent.oidc;

/**
 * Exception thrown when a token is expired (HTTP 401).
 */
public class TokenExpiredException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * @param message the detail message describing the expiration
     */
    public TokenExpiredException(final String message) {
        super(message);
    }
}
