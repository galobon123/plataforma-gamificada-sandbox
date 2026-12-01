package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Signals that an acceptance matched no row (HU-2.1-T3, CA3): the atomic
 * UPDATE found the job already out of {@code RUNNING}, claimed by another
 * run, or gone, so the result is rejected instead of overwriting a winner.
 */
public final class StaleClaimException extends RuntimeException {

    /** Serialization version identifier. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception. The message must never include the result JSON.
     *
     * @param message description of the claim that no longer owns the job
     */
    public StaleClaimException(final String message) {
        super(message);
    }
}
