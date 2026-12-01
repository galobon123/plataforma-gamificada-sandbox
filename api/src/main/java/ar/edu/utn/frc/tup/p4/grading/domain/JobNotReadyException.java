package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Signals that a grading job exists but is not ready to be served yet
 * (HU-3.1-T4): it is {@code PENDING} or {@code DISPATCHED} and unclaimed, so
 * the agent should back off and retry.
 *
 * <p>The message deliberately never includes a run id.
 */
public final class JobNotReadyException extends RuntimeException {

    /** Serialization version identifier. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a generic message.
     *
     * @param jobId {@code grading_job.job_id} that is not ready
     */
    public JobNotReadyException(final long jobId) {
        super("Grading job " + jobId + " is not ready to be served yet.");
    }
}
