package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.DispatchRecord;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import java.time.Duration;

/**
 * Write port of the coordinator step. Every write only acts while the job is
 * still PENDING, so two coordinators can never both move the same job.
 */
public interface GradingJobWriter {

    /**
     * Stores the INFRA_FAILED state the job just reached.
     *
     * @param job the job, already moved to INFRA_FAILED
     * @return true when this call won the write, false when the job was not PENDING
     */
    boolean markInfraFailed(GradingJob job);

    /**
     * Stores the material and the receipt of the dispatch.
     *
     * @param job the job, already moved to DISPATCHED
     * @param record the tarballs, the config and the receipt
     * @return true when this call won the write, false when the job was not PENDING
     */
    boolean markDispatched(GradingJob job, DispatchRecord record);

    /**
     * Counts one more failed download attempt; the job stays PENDING and is
     * not claimed again until the wait is over (issue #422).
     *
     * @param job the job that just failed a download
     * @param wait how long the job stays parked
     * @return true when this call won the write, false when the job was not PENDING
     */
    boolean incrementRetryCount(GradingJob job, Duration wait);

    /**
     * Counts one more failed dispatch attempt, apart from the downloads; the
     * job stays PENDING, unclaimed until the wait is over (#422).
     *
     * @param job the job whose dispatch just failed transiently
     * @param wait how long the job stays parked
     * @return true when this call won the write, false when the job was not PENDING
     */
    boolean incrementDispatchRetryCount(GradingJob job, Duration wait);

    /**
     * Parks a PENDING job until the wait is over without incrementing attempt
     * counters: a dispatch in progress (#440) or a job with no pipeline target (#545).
     *
     * @param job the job to park
     * @param wait how long the job stays parked
     * @return true when this call won the write, false when the job was not PENDING
     */
    default boolean parkPending(final GradingJob job, final Duration wait) {
        return false;
    }

    /**
     * Stores the INFRA_FAILED state for a job that timed out
     * while DISPATCHED (HU-2.4-T1).
     *
     * @param job the job, already moved to INFRA_FAILED
     * @return true when this call won the write, false when the job
     *         was not DISPATCHED
     */
    boolean markInfraFailedFromDispatched(GradingJob job);

    /**
     * Sends a DISPATCHED job back to PENDING for its one switch to the other
     * CI (HU-5.6-T8), counting it.
     *
     * @param job the job, already moved back to PENDING
     * @return true when this call won the write, false when the job was not
     *         DISPATCHED or had already switched
     */
    boolean markRedispatchedFromDispatched(GradingJob job);

    /**
     * Counts the one switch to the other CI of a job still PENDING whose
     * dispatch retries ran out (HU-5.6-T8), and resets those retries.
     *
     * @param job the job, already counted as redispatched
     * @return true when this call won the write, false when the job was not
     *         PENDING or had already switched
     */
    boolean markRedispatchedFromPending(GradingJob job);

    /**
     * Stores the TIMED_OUT state for a job that timed out
     * while RUNNING (HU-2.4-T2).
     *
     * @param job the job, already moved to TIMED_OUT
     * @return true when this call won the write, false when the job
     *         was not RUNNING
     */
    boolean markTimedOutFromRunning(GradingJob job);

    /**
     * Requeues a timed-out RUNNING job back to PENDING once, consuming its
     * automatic infrastructure retry (V38).
     *
     * @param job the job, already moved back to PENDING
     * @return true when this call won the write, false when the job was not
     *         RUNNING or had already spent its automatic retry
     */
    default boolean markRetriedFromRunning(final GradingJob job) {
        return false;
    }
}
