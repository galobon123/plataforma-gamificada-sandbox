package ar.edu.utn.frc.tup.p4.grading.domain;

/**
 * Signals that a grading job is in a state that can never be served
 * (HU-3.1-T4): it already ended ({@code COMPLETED}, {@code INFRA_FAILED} or
 * {@code TIMED_OUT}) or its state is unknown. The agent must not retry.
 *
 * <p>The message deliberately never includes a run id.
 */
public final class JobNotServableException extends RuntimeException {

    /** Serialization version identifier. */
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a generic message.
     *
     * @param jobId {@code grading_job.job_id} that cannot be served
     */
    public JobNotServableException(final long jobId) {
        super("Grading job " + jobId + " is not in a state that can be served.");
    }
}
