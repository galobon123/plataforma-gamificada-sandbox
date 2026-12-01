package ar.edu.utn.frc.tup.p4.security.agent.oidc;

import org.springframework.security.authentication.AuthenticationServiceException;

/**
 * Thrown when the remote JWKS key source is unavailable or fails to respond.
 */
public class JwksUnavailableException extends AuthenticationServiceException {

    /** Serial version UID for serialization. */
    private static final long serialVersionUID = 1L;

    /**
     * @param message detail message
     */
    public JwksUnavailableException(final String message) {
        super(message);
    }

    /**
     * @param message detail message
     * @param cause root cause
     */
    public JwksUnavailableException(final String message, final Throwable cause) {
        super(message, cause);
    }
}
