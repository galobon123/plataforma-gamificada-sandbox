package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import java.time.Instant;
import java.util.List;

/**
 * Port for grading jobs in RUNNING state that may have timed out (HU-2.4-T2).
 */
@FunctionalInterface
public interface RunningGradingJobs {

    /** Default batch size for fetching stale running jobs. */
    int DEFAULT_BATCH_SIZE = 100;

    /**
     * Fetches running jobs that have exceeded their configured timeout plus margin.
     *
     * @param now current instant from clock
     * @param marginSeconds safety margin in seconds
     * @return the stale running jobs; never null
     */
    List<GradingJob> fetchStaleRunning(Instant now, int marginSeconds);

    /**
     * Fetches stale running jobs that exceeded timeout limit.
     *
     * @param now current instant from clock
     * @param marginSeconds safety margin in seconds
     * @param limit maximum number of jobs to fetch
     * @return the stale running jobs; never null
     */
    default List<GradingJob> fetchStaleRunning(Instant now, int marginSeconds, int limit) {
        return fetchStaleRunning(now, marginSeconds);
    }
}
