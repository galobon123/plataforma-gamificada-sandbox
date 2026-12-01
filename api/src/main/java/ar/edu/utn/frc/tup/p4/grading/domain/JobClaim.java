package ar.edu.utn.frc.tup.p4.grading.domain;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;

import java.util.Objects;
import java.util.Optional;

/**
 * Narrow view of who holds a grading job (HU-3.1-T2, HU-5.3-T4): its state, the run
 * that claimed it, and the CI run dispatched for it.
 *
 * @param state         {@code grading_job.state} as stored; may be null
 * @param claimedRunId  {@code grading_job.claimed_run_id}; null when unclaimed
 * @param workflowRunId {@code grading_job.workflow_run_id}; null when CI dispatch had no run id
 */
public record JobClaim(String state, String claimedRunId, String workflowRunId) {

    /** Prefix of every run id issued to a Jenkins agent. */
    private static final String JENKINS_RUN_PREFIX = "jenkins:";

    /**
     * Backward-compatible constructor when workflowRunId is omitted.
     *
     * @param jobState {@code grading_job.state} as stored; may be null
     * @param runId    {@code grading_job.claimed_run_id}; null when unclaimed
     */
    public JobClaim(final String jobState, final String runId) {
        this(jobState, runId, null);
    }

    /**
     * Tells whether the job is running and was claimed by the given run. The
     * attempt is deliberately not compared: the winner is decided by run id.
     *
     * @param runId the run asking; may be null
     * @return true only when the state is {@code RUNNING} and the run id
     *         matches the claimed one
     */
    public boolean isRunningFor(final String runId) {
        return GradingJobState.RUNNING.name().equals(state) && runId != null
                && Objects.equals(claimedRunId, runId);
    }

    /**
     * Tells whether the job is dispatched and still unclaimed.
     *
     * @return true only when the state is {@code DISPATCHED}
     */
    public boolean isDispatched() {
        return GradingJobState.DISPATCHED.name().equals(state);
    }

    /**
     * Tells whether the job is dispatched and can be claimed by the given run (HU-5.3-T4).
     * If {@code workflowRunId} is recorded, only that run matches. If it is null, only a
     * Jenkins run ({@code jenkins:...}) matches (issue #567): a GitHub dispatch without a run
     * id is not claimable. The SQL claim also requires the job to be dispatched to JENKINS.
     *
     * @param runId the run asking; may be null
     * @return true when the state is {@code DISPATCHED} and the run may claim the job
     */
    public boolean isDispatchedFor(final String runId) {
        if (!isDispatched()) {
            return false;
        }
        if (workflowRunId != null) {
            return Objects.equals(workflowRunId, runId);
        }
        return runId != null && runId.startsWith(JENKINS_RUN_PREFIX);
    }

    /**
     * Accepts the job only when it is running for the given run. Otherwise
     * throws AlreadyClaimed (another run), NotReady ({@code PENDING} or
     * {@code DISPATCHED}: retry) or NotServable (terminal, null or unknown).
     *
     * @param jobId {@code grading_job.job_id}, for the exception message
     * @param runId the run asking; may be null
     */
    public void requireRunningFor(final long jobId, final String runId) {
        if (isRunningFor(runId)) {
            return;
        }
        throw rejection(jobId, runId);
    }

    private RuntimeException rejection(final long jobId, final String runId) {
        final Optional<GradingJobState> known = parsed();
        if (known.isEmpty()) {
            return new JobNotServableException(jobId);
        }
        return switch (known.get()) {
            case PENDING -> new JobNotReadyException(jobId);
            case DISPATCHED -> {
                if (workflowRunId != null && !Objects.equals(workflowRunId, runId)) {
                    yield new JobAlreadyClaimedException(jobId);
                }
                yield new JobNotReadyException(jobId);
            }
            case RUNNING -> new JobAlreadyClaimedException(jobId);
            case COMPLETED, INFRA_FAILED, TIMED_OUT -> new JobNotServableException(jobId);
        };
    }

    private Optional<GradingJobState> parsed() {
        if (state == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(GradingJobState.valueOf(state));
        } catch (IllegalArgumentException unknown) {
            return Optional.empty();
        }
    }
}
