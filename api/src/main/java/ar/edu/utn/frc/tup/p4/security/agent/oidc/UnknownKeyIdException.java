package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import org.springframework.security.core.AuthenticationException;

/**
 * Thrown when a JWT token's key identifier ({@code kid}) cannot be resolved
 * against the remote JWKS even after a reload attempt.
 */
public class UnknownKeyIdException extends AuthenticationException {

    /** Serial version UID for serialization. */
    private static final long serialVersionUID = 1L;

    /**
     * @param message the detail message describing the unknown key identifier
     */
    public UnknownKeyIdException(final String message) {
        super(message);
    }

    /**
     * @param message the detail message describing the unknown key identifier
     * @param cause the root cause
     */
    public UnknownKeyIdException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
