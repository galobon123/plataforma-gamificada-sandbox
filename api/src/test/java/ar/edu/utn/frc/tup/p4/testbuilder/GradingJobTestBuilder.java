package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Fluent builder for creating {@link GradingJob} aggregate roots in any state.
 */
@SuppressWarnings("PMD.TooManyFields")
public final class GradingJobTestBuilder {

    /** Default job id. */
    private static final long DEFAULT_JOB_ID = 42L;

    /** Default score earned on completed jobs. */
    private static final BigDecimal DEFAULT_SCORE_EARNED = new BigDecimal("10.0");

    /** Default score max on completed jobs. */
    private static final BigDecimal DEFAULT_SCORE_MAX = new BigDecimal("10.0");

    /** Default normalized result JSON. */
    private static final String DEFAULT_RESULT_JSON = "{\"status\":\"PASSED\",\"score\":10.0}";

    private long jobId = DEFAULT_JOB_ID;
    private UUID executionId = UUID.randomUUID();
    private GradingJobState state = GradingJobState.PENDING;
    private GradingInputs inputs = GradingInputsTestBuilder.aGradingInputs().build();
    private int retryCount = 0;
    private Instant dispatchedAt = Instant.now();
    private String claimedRunId = "run-default-1";
    private int claimedRunAttempt = 1;
    private Instant claimedAt = Instant.now();
    private String result = DEFAULT_RESULT_JSON;
    private BigDecimal scoreEarned = DEFAULT_SCORE_EARNED;
    private BigDecimal scoreMax = DEFAULT_SCORE_MAX;
    private Instant completedAt = Instant.now();

    private GradingJobTestBuilder() {
    }

    /**
     * Creates a builder initialized with sensible PENDING defaults.
     * @return a new builder
     */
    public static GradingJobTestBuilder aGradingJob() {
        return new GradingJobTestBuilder();
    }

    /**
     * Preset builder for a DISPATCHED job.
     * @return builder in DISPATCHED state
     */
    public static GradingJobTestBuilder aDispatchedJob() {
        return new GradingJobTestBuilder().withState(GradingJobState.DISPATCHED);
    }

    /**
     * Preset builder for a RUNNING job.
     * @return builder in RUNNING state
     */
    public static GradingJobTestBuilder aRunningJob() {
        return new GradingJobTestBuilder().withState(GradingJobState.RUNNING);
    }

    /**
     * Preset builder for a COMPLETED job.
     * @return builder in COMPLETED state
     */
    public static GradingJobTestBuilder aCompletedJob() {
        return new GradingJobTestBuilder().withState(GradingJobState.COMPLETED);
    }

    /**
     * Preset builder for an INFRA_FAILED job.
     * @return builder in INFRA_FAILED state
     */
    public static GradingJobTestBuilder anInfraFailedJob() {
        return new GradingJobTestBuilder().withState(GradingJobState.INFRA_FAILED);
    }

    /**
     * Preset builder for a TIMED_OUT job.
     * @return builder in TIMED_OUT state
     */
    public static GradingJobTestBuilder aTimedOutJob() {
        return new GradingJobTestBuilder().withState(GradingJobState.TIMED_OUT);
    }

    /**
     * Overrides the internal job id.
     * @param newJobId job identifier
     * @return this builder
     */
    public GradingJobTestBuilder withJobId(final long newJobId) {
        this.jobId = newJobId;
        return this;
    }

    /**
     * Overrides the public execution UUID.
     * @param newExecutionId execution identifier
     * @return this builder
     */
    public GradingJobTestBuilder withExecutionId(final UUID newExecutionId) {
        this.executionId = newExecutionId;
        return this;
    }

    /**
     * Overrides the target job state.
     * @param targetState job state
     * @return this builder
     */
    public GradingJobTestBuilder withState(final GradingJobState targetState) {
        this.state = targetState;
        return this;
    }

    /**
     * Overrides the grading inputs.
     * @param newInputs grading inputs
     * @return this builder
     */
    public GradingJobTestBuilder withInputs(final GradingInputs newInputs) {
        this.inputs = newInputs;
        return this;
    }

    /**
     * Overrides download attempts spent.
     * @param count retry count
     * @return this builder
     */
    public GradingJobTestBuilder withRetryCount(final int count) {
        this.retryCount = count;
        return this;
    }

    /**
     * Overrides dispatch instant.
     * @param when instant of dispatch
     * @return this builder
     */
    public GradingJobTestBuilder withDispatchedAt(final Instant when) {
        this.dispatchedAt = when;
        return this;
    }

    /**
     * Overrides claiming run id.
     * @param runId runner run id
     * @return this builder
     */
    public GradingJobTestBuilder withClaimedRunId(final String runId) {
        this.claimedRunId = runId;
        return this;
    }

    /**
     * Overrides claiming run attempt.
     * @param attempt attempt number
     * @return this builder
     */
    public GradingJobTestBuilder withClaimedRunAttempt(final int attempt) {
        this.claimedRunAttempt = attempt;
        return this;
    }

    /**
     * Overrides claim instant.
     * @param when instant of claim
     * @return this builder
     */
    public GradingJobTestBuilder withClaimedAt(final Instant when) {
        this.claimedAt = when;
        return this;
    }

    /**
     * Overrides normalized result JSON.
     * @param resultJson JSON string
     * @return this builder
     */
    public GradingJobTestBuilder withResult(final String resultJson) {
        this.result = resultJson;
        return this;
    }

    /**
     * Overrides earned and max scores.
     * @param earned points earned
     * @param max total points
     * @return this builder
     */
    public GradingJobTestBuilder withScores(final BigDecimal earned, final BigDecimal max) {
        this.scoreEarned = earned;
        this.scoreMax = max;
        return this;
    }

    /**
     * Overrides completion instant.
     * @param when instant of completion
     * @return this builder
     */
    public GradingJobTestBuilder withCompletedAt(final Instant when) {
        this.completedAt = when;
        return this;
    }

    /**
     * Constructs the {@link GradingJob} following domain state machine transitions.
     * @return configured grading job aggregate
     */
    public GradingJob build() {
        final GradingJob job = GradingJob.pending(jobId, executionId, inputs, retryCount);
        if (state == GradingJobState.PENDING) {
            return job;
        }

        if (state == GradingJobState.INFRA_FAILED) {
            job.markInfraFailed(completedAt);
            return job;
        }

        job.markDispatched(dispatchedAt);
        if (state == GradingJobState.DISPATCHED) {
            return job;
        }

        job.claim(claimedRunId, claimedRunAttempt, claimedAt);
        if (state == GradingJobState.RUNNING) {
            return job;
        }

        if (state == GradingJobState.COMPLETED) {
            job.acceptResult(result, scoreEarned, scoreMax, completedAt);
            return job;
        }

        if (state == GradingJobState.TIMED_OUT) {
            job.markTimedOut(completedAt);
            return job;
        }

        return job;
    }
}
