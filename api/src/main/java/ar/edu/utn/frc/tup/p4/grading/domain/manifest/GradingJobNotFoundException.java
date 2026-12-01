package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

/**
 * No {@code grading_job} has the requested id. HU-3.1-T2 maps it to 404.
 */
public class GradingJobNotFoundException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** The id that was not found. */
    private final long jobId;

    /**
     * @param missingJobId the id that was not found
     */
    public GradingJobNotFoundException(final long missingJobId) {
        super("grading job " + missingJobId + " not found");
        this.jobId = missingJobId;
    }

    /**
     * @return the id that was not found
     */
    public long getJobId() {
        return jobId;
    }
}
