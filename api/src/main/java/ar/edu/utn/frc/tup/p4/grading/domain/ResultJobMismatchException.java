package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Signals that the {@code job_id} at the root of the delivered result is
 * missing, not a JSON string or different from the path id (HU-3.1-T5). The
 * message never includes the received value.
 */
public final class ResultJobMismatchException extends RuntimeException {

    /** Serialization version identifier. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message fixed description, without the received job_id
     */
    public ResultJobMismatchException(final String message) {
        super(message);
    }
}
