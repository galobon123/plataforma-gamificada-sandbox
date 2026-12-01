package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

/**
 * Thrown when an already consumed per-job token claims the job again (401).
 */
public class TokenAlreadyUsedException extends ar.edu.utn.frc.tup.p4.shared.security.JobTokenAlreadyUsedException {

    /** Serialization id. */
    private static final long serialVersionUID = 1L;

    /**
     * @param message reason, never containing the token
     */
    public TokenAlreadyUsedException(final String message) {
        super(message);
    }
}
