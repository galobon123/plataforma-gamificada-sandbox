package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

/**
 * Handles timeout for grading jobs in RUNNING state (HU-2.4-T2).
 * On the first timeout (`infra_retry_count == 0`), the job is requeued back to
 * PENDING once; a subsequent timeout transitions it from RUNNING to TIMED_OUT.
 */
public final class JobRunningTimeoutStep {

    /** Class logger. */
    private static final Logger LOG = LoggerFactory.getLogger(JobRunningTimeoutStep.class);

    /** Output port to persist job state. */
    private final GradingJobWriter writer;

    /** Routes the cancellation to the destination that took the job. */
    private final PipelineRouter router;

    /** Time source for the transition. */
    private final Clock clock;

    /**
     * @param jobWriter persists the outcome
     * @param pipelineRouter cancels the CI run on the job's destination
     * @param timeSource time source for state transitions
     */
    public JobRunningTimeoutStep(final GradingJobWriter jobWriter,
                                 final PipelineRouter pipelineRouter,
                                 final Clock timeSource) {
        this.writer = Objects.requireNonNull(jobWriter, "jobWriter");
        this.router = Objects.requireNonNull(pipelineRouter, "pipelineRouter");
        this.clock = Objects.requireNonNull(timeSource, "timeSource");
    }

    /**
     * Processes a timed-out running job. The first time (`infra_retry_count == 0`),
     * the job goes back to PENDING so a fresh run can grade it; otherwise it ends
     * TIMED_OUT.
     *
     * @param job the job in RUNNING state
     */
    public void process(final GradingJob job) {
        Objects.requireNonNull(job, "job");
        if (job.getInfraRetryCount() == 0) {
            retryOnce(job);
            return;
        }
        job.markTimedOut(clock.instant());
        final boolean won = writer.markTimedOutFromRunning(job);
        if (!won) {
            LOG.info("Job {} was not updated to TIMED_OUT (was no longer RUNNING)", job.getJobId());
            return;
        }
        LOG.warn("Job {} timed out in RUNNING state; transitioned RUNNING -> TIMED_OUT", job.getJobId());
        cancelQuietly(job.getJobId(), router.targetOf(job.getJobId()));
    }

    private void retryOnce(final GradingJob job) {
        final Runnable cancelOriginal = router.captureCancel(job.getJobId());
        job.markRetriedFromRunning();
        if (!writer.markRetriedFromRunning(job)) {
            LOG.info("Job {} was not retried from RUNNING (no longer RUNNING or already retried)", job.getJobId());
            return;
        }
        LOG.warn("Job {} timed out in RUNNING state; requeued RUNNING -> PENDING for its single retry", job.getJobId());
        runQuietly(job.getJobId(), cancelOriginal);
    }

    private void cancelQuietly(final long jobId, final Optional<PipelineTarget> target) {
        try {
            if (target.isEmpty()) {
                LOG.warn("Job {} has no pipeline target recorded; cancel skipped", jobId);
                return;
            }
            router.cancel(jobId, target.get());
        } catch (final RuntimeException ex) {
            LOG.error("Failed to cancel job {} in pipeline", jobId, ex);
        }
    }

    // The captured run is the one cancelled: whatever the job gets dispatched next is left alone.
    private void runQuietly(final long jobId, final Runnable cancellation) {
        try {
            cancellation.run();
        } catch (final RuntimeException ex) {
            LOG.error("Failed to cancel job {} in pipeline", jobId, ex);
        }
    }
}
