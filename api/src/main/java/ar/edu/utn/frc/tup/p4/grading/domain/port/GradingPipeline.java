package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.DispatchReceipt;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;

/**
 * Output port to the CI that runs grading jobs. The result does not come
 * back through this port: it arrives through the agent protocol.
 */
public interface GradingPipeline {

    /**
     * Starts a run on the destination (HU-10.2-T2); idempotent by job id.
     * @param job the job to run
     * @param target the destination the job must be dispatched to
     * @return the receipt of the dispatch
     * @throws TransientDispatchException if the CI cannot take it now
     * @throws PermanentDispatchException if retrying will not help
     */
    DispatchReceipt dispatch(GradingJob job, PipelineTarget target);

    /**
     * Starts a run like {@link #dispatch(GradingJob, PipelineTarget)}, telling the CI the longest the run may take
     * so it can size the credentials it hands the agent. A CI that sizes nothing by it ignores the budget.
     *
     * @param job the job to run
     * @param target the destination the job must be dispatched to
     * @param runBudgetSec the longest the run may take in seconds, or {@code null} for a job without a
     *        per-component run (it keeps the default credential lifetime)
     * @return the receipt of the dispatch
     * @throws TransientDispatchException if the CI cannot take it now
     * @throws PermanentDispatchException if retrying will not help
     */
    default DispatchReceipt dispatch(GradingJob job, PipelineTarget target, Integer runBudgetSec) {
        return dispatch(job, target);
    }

    /**
     * Asks the CI to cancel the job on the given destination (HU-10.2-T2).
     * Best effort: it must not fail when the CI cannot cancel.
     *
     * @param jobId the job to cancel
     * @param target the destination the job was dispatched to
     */
    void cancel(long jobId, PipelineTarget target);

    /**
     * Captures NOW the identity of the run of the job (dispatch record, build or run id, token ids) and
     * returns the cancellation of exactly that run. Callers capture before moving the job out of its state and
     * run the result only once the move is won, so a redispatch that follows right away is never cancelled
     * nor has its credentials revoked. The default cancels whatever the job has when it runs.
     *
     * @param jobId the job whose current run is captured
     * @param target the destination the job was dispatched to
     * @return the best-effort cancellation of the captured run; running it must not throw. The capture itself may
     *         fail (adapters read the database), so callers go through {@code PipelineRouter.captureCancel},
     *         which turns a failed capture into a logged no-op
     */
    default Runnable captureRun(long jobId, PipelineTarget target) {
        return () -> cancel(jobId, target);
    }

    /**
     * Tells which CI this adapter talks to.
     *
     * @return the executor kind
     */
    PipelineTargetKind kind();
}
