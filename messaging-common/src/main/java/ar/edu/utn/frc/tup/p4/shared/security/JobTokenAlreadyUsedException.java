package ar.edu.utn.frc.tup.p4.shared.security;

/** Raised when an atomic attempt to consume a per-job token loses a race. */
public class JobTokenAlreadyUsedException extends RuntimeException {

    /** Serialization id. */
    private static final long serialVersionUID = 1L;

    /**
     * @param message reason, never containing the token
     */
    public JobTokenAlreadyUsedException(final String message) {
        super(message);
    }
}
