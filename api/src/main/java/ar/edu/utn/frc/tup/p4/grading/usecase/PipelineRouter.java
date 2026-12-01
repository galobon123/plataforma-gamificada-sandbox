package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.DispatchReceipt;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Registry of pipeline adapters plus per-destination routing
 * (HU-5.6-T6, HU-10.2-T2). Dispatch picks the adapter for the
 * destination's kind; cancel looks up the destination the job was
 * dispatched to, so changing the default target never moves the
 * jobs already in flight.
 */
public final class PipelineRouter {

    /** Class logger. */
    private static final Logger LOG = LoggerFactory.getLogger(PipelineRouter.class);

    /** Registered pipelines keyed by the CI they talk to. */
    private final Map<PipelineTargetKind, GradingPipeline> byKind = new EnumMap<>(PipelineTargetKind.class);

    /** Destinations the router resolves jobs against. */
    private final PipelineTargets targets;

    /**
     * @param pipelines every registered CI adapter
     * @param pipelineTargets registered execution destinations
     * @throws IllegalStateException when two pipelines share a kind, since
     *         dispatch and cancel could then pick different ones (#352)
     */
    public PipelineRouter(final List<GradingPipeline> pipelines,
                          final PipelineTargets pipelineTargets) {
        Objects.requireNonNull(pipelines, "pipelines");
        this.targets = Objects.requireNonNull(pipelineTargets, "pipelineTargets");
        for (final GradingPipeline pipeline : pipelines) {
            if (byKind.putIfAbsent(pipeline.kind(), pipeline) != null) {
                throw new IllegalStateException(
                        "More than one GradingPipeline is registered for kind " + pipeline.kind());
            }
        }
    }

    /**
     * Dispatches through the adapter of the job's destination (HU-10.2-T2).
     * @param job the job to dispatch
     * @param targetId destination assigned to the job
     * @param runBudgetSec the longest the run may take in seconds, or {@code null} for a job without a
     *        per-component run; the adapter sizes the agent credentials with it
     * @return the receipt of the dispatch
     * @throws TransientDispatchException when the destination is unknown or
     *         no adapter talks to it, so the job waits PENDING for a retry
     */
    public DispatchReceipt dispatch(final GradingJob job, final long targetId, final Integer runBudgetSec) {
        Objects.requireNonNull(job, "job");
        final PipelineTarget target = targets.findById(targetId)
                .orElseThrow(() -> new TransientDispatchException(
                        "Unknown pipeline target " + targetId));
        final GradingPipeline pipeline = byKind.get(target.kind());
        if (pipeline == null) {
            throw new TransientDispatchException(
                    "No GradingPipeline is registered for kind " + target.kind());
        }
        return pipeline.dispatch(job, target, runBudgetSec);
    }

    /**
     * Cancels the job on the destination it was dispatched to
     * (HU-10.2-T2). Best effort: when the destination cannot be
     * resolved the cancel is skipped and a WARN is logged.
     *
     * @param jobId the job to cancel
     */
    public void cancel(final long jobId) {
        final Optional<PipelineTarget> target = targetOf(jobId);
        if (target.isEmpty()) {
            LOG.warn("Job {} has no pipeline target recorded; cancel skipped", jobId);
            return;
        }
        cancel(jobId, target.get());
    }

    /**
     * Captures the run the job has now on the destination it was dispatched to and returns its cancellation. Read
     * it BEFORE the job leaves its state and run it only after the transition is won: a fast redispatch then
     * keeps its own run and credentials. Best effort: with no destination, no adapter, or a capture that fails
     * (the destination lookup and the adapters read the database) it returns a no-op that has already logged a
     * WARN, so the caller's transition is never aborted by the capture.
     *
     * @param jobId the job to cancel
     * @return the cancellation, never null
     */
    public Runnable captureCancel(final long jobId) {
        try {
            return doCaptureCancel(jobId);
        } catch (final RuntimeException ex) {
            LOG.warn("Could not capture the run of job {}; cancel skipped", jobId, ex);
            return () -> { };
        }
    }

    private Runnable doCaptureCancel(final long jobId) {
        final Optional<PipelineTarget> target = targetOf(jobId);
        if (target.isEmpty()) {
            LOG.warn("Job {} has no pipeline target recorded; cancel skipped", jobId);
            return () -> { };
        }
        final GradingPipeline pipeline = byKind.get(target.get().kind());
        if (pipeline == null) {
            LOG.warn("Job {} targets {} but no GradingPipeline is registered; cancel skipped",
                    jobId, target.get().kind());
            return () -> { };
        }
        return pipeline.captureRun(jobId, target.get());
    }

    /**
     * @param jobId the grading job id
     * @return the target the job was dispatched to, read now (HU-5.6-T8: a
     *         redispatch captures it before the job is pinned to another CI)
     */
    public Optional<PipelineTarget> targetOf(final long jobId) {
        return targets.findByJobId(jobId);
    }

    /**
     * Cancels the job on an already resolved destination. Best effort: when
     * no adapter talks to it the cancel is skipped and a WARN is logged.
     *
     * @param jobId the job to cancel
     * @param target the destination the original run was dispatched to
     */
    public void cancel(final long jobId, final PipelineTarget target) {
        final GradingPipeline pipeline = byKind.get(target.kind());
        if (pipeline == null) {
            LOG.warn("Job {} targets {} but no GradingPipeline is registered;"
                    + " cancel skipped", jobId, target.kind());
            return;
        }
        pipeline.cancel(jobId, target);
    }
}
