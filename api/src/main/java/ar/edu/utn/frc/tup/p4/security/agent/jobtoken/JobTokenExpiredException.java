package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

/**
 * Thrown when a per-job token is well formed and signed but past its exp.
 */
public class JobTokenExpiredException extends InvalidJobTokenException {

    /** Serialization id. */
    private static final long serialVersionUID = 1L;

    /**
     * @param message reason, never containing the token
     */
    public JobTokenExpiredException(final String message) {
        super(message);
    }
}
