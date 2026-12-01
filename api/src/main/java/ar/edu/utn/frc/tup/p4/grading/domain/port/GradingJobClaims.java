package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.JobClaim;

import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Claims grading jobs for agent runs (HU-3.1-T2).
 */
public interface GradingJobClaims {

    /**
     * Runs the complete claim-and-token-consumption decision atomically.
     * Implementations that persist claims must roll back when {@code work}
     * throws so retryable claim errors do not spend an agent token.
     *
     * @param work claim decision to execute
     * @param <T> result type
     * @return the decision result
     */
    <T> T inTransaction(Supplier<T> work);

    /**
     * Atomically moves a {@code DISPATCHED} job to {@code RUNNING} and records
     * the claiming run.
     *
     * @param jobId      {@code grading_job.job_id}
     * @param runId      the claiming run id
     * @param runAttempt the claiming run attempt
     * @param claimedAt  the claim instant
     * @param runBudgetSec seconds the run may take before the RUNNING watchdog gives up on it, or null to keep the
     *                   timeout of the job's own config
     * @return true when this call won the claim; false when no row matched
     */
    boolean claimDispatched(long jobId, String runId, int runAttempt,
                            Instant claimedAt, Integer runBudgetSec);

    /**
     * Reads who currently holds a job.
     *
     * @param jobId {@code grading_job.job_id}
     * @return the job's state and claiming run, or empty when it does not exist
     */
    Optional<JobClaim> currentClaim(long jobId);
}
