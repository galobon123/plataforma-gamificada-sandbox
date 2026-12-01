package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import java.util.List;
import java.util.Optional;

/**
 * Port for the jobs waiting to be graded. The type is the unified
 * HU-2.1 aggregate.
 */
public interface PendingGradingJobs {

    /**
     * Claims a batch of pending jobs. They stay locked until the caller's
     * transaction ends, so call this inside one.
     *
     * @param batchSize the maximum number of jobs to return
     * @return the pending jobs, at most {@code batchSize}; never null
     */
    List<GradingJob> fetchPending(int batchSize);

    /**
     * Claims a job still PENDING with its listed attempt counters, locked like
     * {@link #fetchPending} (issues #259 and #422).
     * @param jobId the job to claim
     * @param observedRetryCount the download retry count seen in the listing
     * @param observedDispatchRetryCount dispatch retries seen in the listing
     * @return the job; empty when changed, not PENDING, parked or locked
     */
    Optional<GradingJob> claim(long jobId, int observedRetryCount, int observedDispatchRetryCount);
}
