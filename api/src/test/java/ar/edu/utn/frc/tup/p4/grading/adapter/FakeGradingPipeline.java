package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.domain.DispatchReceipt;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchInProgressException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * In-memory CI for tests. Idempotent by job id; not thread-safe.
 */
public class FakeGradingPipeline implements GradingPipeline {

    /** How the next dispatches behave. */
    public enum Mode {
        /** Dispatches launch a run. */
        SUCCESS,
        /** Dispatches fail with a transient failure. */
        TRANSIENT_FAILURE,
        /** Dispatches fail with a permanent failure. */
        PERMANENT_FAILURE,
        /** Dispatches find a dispatch still under way. */
        IN_PROGRESS
    }

    private final Map<Long, DispatchReceipt> receipts = new HashMap<>();
    private final List<Long> dispatchedTargets = new ArrayList<>();
    private final List<Integer> runBudgets = new ArrayList<>();
    private final List<Long> cancelledTargets = new ArrayList<>();
    private final PipelineTargetKind kind;
    private Mode mode = Mode.SUCCESS;
    private Duration inProgressWait;
    private Long retryAfterSeconds;

    /** Creates a fake that reports GitHub Actions. */
    public FakeGradingPipeline() {
        this(PipelineTargetKind.GITHUB_ACTIONS);
    }

    /**
     * Creates a fake that reports the given kind.
     *
     * @param kind the executor kind to report
     */
    public FakeGradingPipeline(final PipelineTargetKind kind) {
        this.kind = kind;
    }

    /**
     * Changes how the next dispatches behave.
     *
     * @param newMode the new mode
     */
    public void setMode(final Mode newMode) {
        this.mode = newMode;
    }

    /**
     * @param wait remaining lease reported by the fake CI
     */
    public void setInProgressWait(final Duration wait) {
        this.inProgressWait = wait;
    }

    /**
     * Sets the server-suggested wait for transient dispatch failures.
     *
     * @param seconds the retry delay in seconds
     */
    public void setRetryAfterSeconds(final Long seconds) {
        this.retryAfterSeconds = seconds;
    }

    @Override
    public DispatchReceipt dispatch(final GradingJob job, final PipelineTarget target, final Integer runBudgetSec) {
        runBudgets.add(runBudgetSec);
        return dispatch(job, target);
    }

    /**
     * Lists the run budgets passed along the budget-carrying dispatch, in call order ({@code null} for a job
     * without one).
     *
     * @return the run budgets
     */
    public List<Integer> runBudgets() {
        return new ArrayList<>(runBudgets);
    }

    @Override
    public DispatchReceipt dispatch(final GradingJob job, final PipelineTarget target) {
        if (mode == Mode.TRANSIENT_FAILURE) {
            throw new TransientDispatchException("fake transient failure", retryAfterSeconds);
        }
        if (mode == Mode.PERMANENT_FAILURE) {
            throw new PermanentDispatchException("fake permanent failure");
        }
        if (mode == Mode.IN_PROGRESS) {
            throw new DispatchInProgressException("fake dispatch in flight", inProgressWait);
        }
        dispatchedTargets.add(target.id());
        return receipts.computeIfAbsent(job.getJobId(),
                id -> new DispatchReceipt("fake-run-" + (receipts.size() + 1)));
    }

    /**
     * Tells how many runs were actually launched.
     *
     * @return the number of launched runs
     */
    public int runsLaunched() {
        return receipts.size();
    }

    /**
     * Lists the destination ids passed to dispatch, in call order.
     *
     * @return the dispatched destination ids
     */
    public List<Long> dispatchedTargets() {
        return List.copyOf(dispatchedTargets);
    }

    /**
     * Lists the destination ids passed to cancel, in call order.
     *
     * @return the cancelled destination ids
     */
    public List<Long> cancelledTargets() {
        return List.copyOf(cancelledTargets);
    }

    @Override
    public void cancel(final long jobId, final PipelineTarget target) {
        cancelledTargets.add(target.id());
    }

    @Override
    public PipelineTargetKind kind() {
        return kind;
    }
}
