package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.grading.domain.JobClaim;

/**
 * Fluent builder for creating {@link JobClaim} value objects for claim assertions.
 */
public final class JobClaimTestBuilder {

    /** Default state for a claimable job. */
    private static final String DEFAULT_STATE = "DISPATCHED";

    /** Default workflow run id from GitHub Actions dispatch. */
    private static final String DEFAULT_WORKFLOW_RUN_ID = "run-1001";

    private String state = DEFAULT_STATE;
    private String claimedRunId;
    private String workflowRunId = DEFAULT_WORKFLOW_RUN_ID;

    private JobClaimTestBuilder() {
    }

    /**
     * Entrypoint for builder with DISPATCHED defaults.
     * @return a new builder
     */
    public static JobClaimTestBuilder aJobClaim() {
        return new JobClaimTestBuilder();
    }

    /**
     * Preset for an already RUNNING claimed job.
     * @param runId claimed run id
     * @return builder in RUNNING state
     */
    public static JobClaimTestBuilder anAlreadyClaimedJob(final String runId) {
        final JobClaimTestBuilder builder = new JobClaimTestBuilder();
        builder.state = "RUNNING";
        builder.claimedRunId = runId;
        builder.workflowRunId = runId;
        return builder;
    }

    /**
     * Preset for a job in PENDING state.
     * @return builder in PENDING state
     */
    public static JobClaimTestBuilder aPendingClaim() {
        final JobClaimTestBuilder builder = new JobClaimTestBuilder();
        builder.state = "PENDING";
        builder.workflowRunId = null;
        return builder;
    }

    /**
     * Overrides state string.
     * @param newState state name
     * @return this builder
     */
    public JobClaimTestBuilder withState(final String newState) {
        this.state = newState;
        return this;
    }

    /**
     * Overrides claimed run id.
     * @param runId runner run id
     * @return this builder
     */
    public JobClaimTestBuilder withClaimedRunId(final String runId) {
        this.claimedRunId = runId;
        return this;
    }

    /**
     * Overrides dispatched workflow run id.
     * @param runId workflow run id
     * @return this builder
     */
    public JobClaimTestBuilder withWorkflowRunId(final String runId) {
        this.workflowRunId = runId;
        return this;
    }

    /**
     * Builds the {@link JobClaim} instance.
     * @return configured job claim
     */
    public JobClaim build() {
        return new JobClaim(state, claimedRunId, workflowRunId);
    }
}
