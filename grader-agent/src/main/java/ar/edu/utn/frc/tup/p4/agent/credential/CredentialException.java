package ar.edu.utn.frc.tup.p4.agent.credential;

/** A bearer token could not be obtained; the message never has the token or a body. */
public final class CredentialException extends Exception {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message the failure kind or status code
     */
    public CredentialException(String message) {
        super(message);
    }

    /**
     * Creates the exception keeping a transport failure as the cause.
     *
     * @param message the failure kind
     * @param cause   the transport failure
     */
    public CredentialException(String message, Throwable cause) {
        super(message, cause);
    }
}
