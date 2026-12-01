package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Signals that a grading job cannot be claimed by the requesting run
 * (HU-3.1-T2): it is no longer {@code DISPATCHED} and another run holds it.
 *
 * <p>The message deliberately never includes the winning run id.
 */
public final class JobAlreadyClaimedException extends RuntimeException {

    /** Serialization version identifier. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a generic message.
     *
     * @param jobId {@code grading_job.job_id} that could not be claimed
     */
    public JobAlreadyClaimedException(final long jobId) {
        super("Grading job " + jobId + " is not available to be claimed.");
    }
}
