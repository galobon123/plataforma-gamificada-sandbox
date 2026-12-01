package ar.edu.utn.frc.tup.p4.grading.domain.target;

/**
 * Thrown when a referenced credential is not configured, blank, or not allowed
 * by the configured prefix policy. The message only names the variable, never a secret.
 */
public class CredentialUnavailableException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a safe description containing only the variable name.
     *
     * @param message the failure description
     */
    public CredentialUnavailableException(final String message) {
        super(message);
    }
}
