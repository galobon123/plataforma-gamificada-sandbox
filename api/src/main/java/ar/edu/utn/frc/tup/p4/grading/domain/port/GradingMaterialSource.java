package ar.edu.utn.frc.tup.p4.grading.domain.port;

import java.util.Optional;

/**
 * Reads the stored tarballs of a grading job for the agent (HU-3.1-T2).
 * The material is served only while the job is RUNNING and only to the run
 * that claimed it; every other case is empty, so the caller cannot tell a
 * missing job from someone else's. Reading never changes the job.
 */
public interface GradingMaterialSource {

    /**
     * @param jobId {@code grading_job.job_id}
     * @param runId the calling run
     * @return the stored source tarball, or empty when the job is missing, not
     *         RUNNING, claimed by another run, or the column is NULL
     */
    Optional<byte[]> source(long jobId, String runId);

    /**
     * @param jobId {@code grading_job.job_id}
     * @param runId the calling run
     * @return the stored tests tarball, or empty when the job is missing, not
     *         RUNNING, claimed by another run, or the column is NULL
     */
    Optional<byte[]> tests(long jobId, String runId);
}
