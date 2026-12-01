package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.executions.domain.FailureCause;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

/**
 * Handles timeout for grading jobs in DISPATCHED state (HU-2.4-T1).
 * When a job exceeds the timeout without requesting a manifest, it transitions
 * from DISPATCHED to INFRA_FAILED.
 */
public final class JobTimeoutStep {

    /** Class logger. */
    private static final Logger LOG = LoggerFactory.getLogger(JobTimeoutStep.class);

    /** Output port to persist job state. */
    private final GradingJobWriter writer;

    /** Routes the cancellation to the destination that took the job. */
    private final PipelineRouter router;

    /** Finds the target of the other CI for the one redispatch. */
    private final PipelineTargetResolver resolver;

    /** Time source for the transition. */
    private final Clock clock;

    /**
     * @param jobWriter persists the outcome
     * @param pipelineRouter cancels the CI run on the job's destination
     * @param targetResolver finds the target of the other CI for the one redispatch
     * @param timeSource time source for state transitions
     */
    public JobTimeoutStep(final GradingJobWriter jobWriter,
                          final PipelineRouter pipelineRouter,
                          final PipelineTargetResolver targetResolver,
                          final Clock timeSource) {
        this.writer = Objects.requireNonNull(jobWriter, "jobWriter");
        this.router = Objects.requireNonNull(pipelineRouter, "pipelineRouter");
        this.resolver = Objects.requireNonNull(targetResolver, "targetResolver");
        this.clock = Objects.requireNonNull(timeSource, "timeSource");
    }

    /**
     * Processes a timed-out dispatched job. The first time, and only when an
     * active target of the other CI exists, the job goes back to PENDING so it
     * is dispatched there (HU-5.6-T8); otherwise it ends INFRA_FAILED.
     *
     * @param job the job in DISPATCHED state
     */
    public void process(final GradingJob job) {
        Objects.requireNonNull(job, "job");
        if (job.getRedispatchCount() == 0 && hasOtherKind(job)) {
            redispatch(job);
            return;
        }
        job.markInfraFailed(clock.instant(), FailureCause.NOT_CLAIMED);
        final boolean won = writer.markInfraFailedFromDispatched(job);
        if (!won) {
            LOG.info("Job {} was not updated to INFRA_FAILED (was no longer DISPATCHED)", job.getJobId());
            return;
        }
        LOG.warn("Job {} timed out waiting for manifest; transitioned DISPATCHED -> INFRA_FAILED", job.getJobId());
        cancelQuietly(job.getJobId(), router.targetOf(job.getJobId()));
    }

    // Checked before switching: the job must not leave DISPATCHED for a CI that does not exist.
    private boolean hasOtherKind(final GradingJob job) {
        try {
            resolver.resolveOtherKind(job.getJobId());
            return true;
        } catch (final NoPipelineTargetAvailableException ex) {
            LOG.info("Job {} cannot move to the other CI: {}", job.getJobId(), ex.getMessage());
            return false;
        }
    }

    /*
     * Cancel order: the original target is read BEFORE the switch and the run is
     * cancelled only AFTER the guarded UPDATE is won. Cancelling first would kill a
     * run that claimed the job meanwhile; reading the target after the switch would
     * race the next dispatch, which overwrites it. The new dispatch goes to the other
     * kind, so a slow cancel never hits the new run, and the late claim or result of
     * the original run is rejected by the state and claimed_run_id guards.
     */
    private void redispatch(final GradingJob job) {
        final Runnable cancelOriginal = router.captureCancel(job.getJobId());
        job.markRedispatched();
        if (!writer.markRedispatchedFromDispatched(job)) {
            LOG.info("Job {} was not redispatched (no longer DISPATCHED or already redispatched)", job.getJobId());
            return;
        }
        LOG.warn("Job {} timed out waiting for manifest; redispatching DISPATCHED -> PENDING to the other CI"
                + " (was {})", job.getJobId(), job.getExecutorKind());
        runQuietly(job.getJobId(), cancelOriginal);
    }

    // The captured run is the one cancelled: whatever the job gets dispatched next is left alone.
    private void runQuietly(final long jobId, final Runnable cancellation) {
        try {
            cancellation.run();
        } catch (final RuntimeException ex) {
            LOG.error("Failed to cancel job {} in pipeline", jobId, ex);
        }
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
}
