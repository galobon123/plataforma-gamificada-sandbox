package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Signals that the delivered result is not exactly one UTF-8 JSON object
 * (HU-3.1-T5). The message never includes the body.
 */
public final class InvalidAgentResultException extends RuntimeException {

    /** Serialization version identifier. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message fixed description of the failed rule, without body content
     */
    public InvalidAgentResultException(final String message) {
        super(message);
    }
}
