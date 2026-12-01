package ar.edu.utn.frc.tup.p4.executions.domain;

/**
 * The six states of a grading job (HU-2.1-T2). {@code COMPLETED} only means
 * "the result was accepted", whatever {@code status} the agent reported
 * inside the result JSON: the public wording belongs to HU-7.1.
 */
public enum GradingJobState {

    /** Created by the coordinator, material not downloaded yet. */
    PENDING,

    /** Handed to an executor through the {@code GradingPipeline} port. */
    DISPATCHED,

    /** A run claimed the manifest and is grading right now. */
    RUNNING,

    /** The result of the claiming run was accepted. */
    COMPLETED,

    /** The infrastructure failed the job (download gave out, manifest never asked for). */
    INFRA_FAILED,

    /** The coordinator closed a running job that outlived its window. */
    TIMED_OUT;

    /**
     * The transition table of HU-2.1-T2, the single source of truth for what
     * the machine allows. Every edge not listed here is rejected by
     * {@code GradingJob} (CA2), including anything that tries to reopen a
     * terminal state such as {@code COMPLETED -> RUNNING}.
     * @param target the state the job would move to
     * @return {@code true} when the edge belongs to the spec table
     */
    public boolean canMoveTo(final GradingJobState target) {
        return switch (this) {
            // Coordinator: after dispatching, and when the download fails for good.
            case PENDING -> target == DISPATCHED || target == INFRA_FAILED;
            // A run claims the manifest; the coordinator gives up when none is asked for,
            // or sends the job back to PENDING once to try the other CI (HU-5.6-T8).
            case DISPATCHED -> target == RUNNING || target == INFRA_FAILED || target == PENDING;
            // The claiming run accepts the result; the coordinator closes on timeout.
            case RUNNING -> target == COMPLETED || target == TIMED_OUT;
            // Terminal: nothing reopens them.
            case COMPLETED, INFRA_FAILED, TIMED_OUT -> false;
        };
    }
}
