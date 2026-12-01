package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import java.time.Instant;
import java.util.List;

/**
 * Port for grading jobs in DISPATCHED state that may have timed out
 * waiting for a manifest (HU-2.4-T1).
 */
public interface DispatchedGradingJobs {

    /**
     * Lists the dispatched jobs whose dispatchedAt is before the threshold.
     * Two callers may list the same jobs; the writer's transition decides.
     *
     * @param threshold instant before which jobs are considered stale
     * @param batchSize maximum number of jobs to return
     * @return the stale dispatched jobs, at most {@code batchSize}; never null
     */
    List<GradingJob> fetchStaleDispatched(Instant threshold, int batchSize);
}
