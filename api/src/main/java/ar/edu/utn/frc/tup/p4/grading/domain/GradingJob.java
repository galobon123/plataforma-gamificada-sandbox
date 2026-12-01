package ar.edu.utn.frc.tup.p4.grading.domain;

import ar.edu.utn.frc.tup.p4.executions.domain.FailureCause;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Grading job aggregate root (HU-2.1). Rich domain model: the state machine
 * of HU-2.1-T2 lives here, so an edge the spec forbids never reaches the
 * database. It holds the state columns of V13 that the transitions decide.
 * <p>Concurrency: HU-2.1-T3 wins CA3's race with one atomic {@code UPDATE}
 * in the persistence layer, because two in-memory objects can both believe
 * they own the row.</p>
 */
public final class GradingJob {

    /** Maximum length of the stored infrastructure failure detail; matches {@code failure_detail} (V55). */
    public static final int FAILURE_DETAIL_MAX_LENGTH = 500;

    /** Internal job id ({@code grading_job.job_id}); one per execution. */
    private final long jobId;

    /** Public execution being graded. */
    private final UUID executionId;

    /** Current position in the state machine. */
    private GradingJobState state;

    /** Run id that claimed the manifest; still {@code null} before the claim. */
    private String claimedRunId;

    /** Attempt number of the claiming run. */
    private int claimedRunAttempt;

    /** When the job was created; {@code null} when the reader did not load it. */
    private Instant createdAt;

    /** When the coordinator dispatched it; still {@code null} while PENDING. */
    private Instant dispatchedAt;

    /** When the claiming run took the manifest; still {@code null} while DISPATCHED. */
    private Instant claimedAt;

    /** Instant the job reached a terminal state, any of the three. */
    private Instant completedAt;

    /** Normalized result JSON, including the status reported by the agent. */
    private String result;

    /** Points earned by the submission. */
    private BigDecimal scoreEarned;

    /** Total points available for the exercise. */
    private BigDecimal scoreMax;

    /** What to fetch for this job; {@code null} when the reader did not load it. */
    private final GradingInputs inputs;

    /** Download attempts already spent, from {@code grading_job.retry_count}. */
    private final int retryCount;

    /** Dispatch attempts already spent (issue #422). */
    private int dispatchRetryCount;

    /** Switches to the other CI already made (HU-5.6-T8); a job switches once in total. */
    private int redispatchCount;

    /** Automatic infrastructure retries already spent (V38); capped at 1. */
    private int infraRetryCount;

    /** CI that took the dispatch; {@code null} for legacy rows. */
    private PipelineTargetKind executorKind;

    /** Draft {@code grading.yml} of a dry-run (HU-9.2); {@code null} for a real job. */
    private final String draftConfig;

    /** Technical cause of failure when INFRA_FAILED or TIMED_OUT (HU-12.1-T2). */
    private FailureCause failureCause;

    /** Short detail of an infrastructure failure, capped at {@link #FAILURE_DETAIL_MAX_LENGTH}; may be null. */
    private String failureDetail;

    /** Organization that owns the job. */
    private UUID organizationId;

    /** Profile the job was accepted with; {@code null} when the reader did not load it. */
    private String profileId;

    /** Catalog data frozen at accept (HU-12.3-T2); {@code null} for a legacy row or until loaded. */
    private ToolSnapshot toolSnapshot;

    /** Reads the snapshot on first use; {@code null} for a legacy row or an already loaded snapshot. */
    private Supplier<ToolSnapshot> toolSnapshotLoader;

    /** Stack id by component id the dispatch declared ({@code component_stacks}); empty when it declared none. */
    private Map<String, String> componentStacks = Map.of();

    private GradingJob(final long newJobId, final UUID newExecutionId, final GradingInputs newInputs,
                       final int newRetryCount, final int newDispatchRetryCount, final String newDraftConfig) {
        this.retryCount = newRetryCount;
        this.dispatchRetryCount = newDispatchRetryCount;
        this.draftConfig = newDraftConfig;
        this.jobId = newJobId;
        this.executionId = newExecutionId;
        this.inputs = newInputs;
        this.state = GradingJobState.PENDING;
    }

    /**
     * Factory for a new job in PENDING state (CA1: jobs are born PENDING).
     * @param jobId internal id assigned by the sequence
     * @param executionId execution being graded
     * @return a new job in {@code PENDING}
     */
    public static GradingJob pending(final long jobId, final UUID executionId) {
        return new GradingJob(jobId, executionId, null, 0, 0, null);
    }

    /**
     * Factory for a PENDING job that also carries what the coordinator fetches.
     * @param jobId internal id assigned by the sequence
     * @param executionId execution being graded
     * @param inputs the repositories and the {@code grading.yml} path
     * @return a new job in {@code PENDING}
     */
    public static GradingJob pending(final long jobId, final UUID executionId, final GradingInputs inputs) {
        return new GradingJob(jobId, executionId, inputs, 0, 0, null);
    }

    /**
     * Factory for a PENDING job that already spent some download attempts.
     * @param jobId internal id assigned by the sequence
     * @param executionId execution being graded
     * @param inputs the repositories and the {@code grading.yml} path
     * @param retryCount download attempts already spent
     * @return a new job in {@code PENDING}
     */
    public static GradingJob pending(final long jobId, final UUID executionId, final GradingInputs inputs,
                                     final int retryCount) {
        return new GradingJob(jobId, executionId, inputs, retryCount, 0, null);
    }

    /**
     * @param jobId internal id of the PENDING dry-run job (HU-9.2)
     * @param executionId dry-run id, graded with its draft
     * @param inputs the repositories and the tests path
     * @param retryCount download attempts already spent
     * @param draftConfig the draft {@code grading.yml}
     * @return a new job in {@code PENDING}
     */
    public static GradingJob pending(final long jobId, final UUID executionId, final GradingInputs inputs,
                                     final int retryCount, final String draftConfig) {
        return new GradingJob(jobId, executionId, inputs, retryCount, 0, draftConfig);
    }

    /**
     * @param jobId internal id of the PENDING job
     * @param executionId execution being graded
     * @param inputs the repositories and the tests path
     * @param attempts download and dispatch attempts already spent
     * @param draftConfig the draft {@code grading.yml}, null for a real job
     * @return a new job in {@code PENDING}
     */
    public static GradingJob pending(final long jobId, final UUID executionId, final GradingInputs inputs,
                                     final JobAttempts attempts, final String draftConfig) {
        final GradingJob job = new GradingJob(jobId, executionId, inputs, attempts.downloads(),
                attempts.dispatches(), draftConfig);
        job.redispatchCount = attempts.redispatches();
        return job;
    }

    /**
     * Factory for a job in DISPATCHED state (HU-2.4-T1).
     *
     * @param jobId internal id assigned by the sequence
     * @param executionId execution being graded
     * @param dispatchedAt instant the dispatch was handed out
     * @return a new job in {@code DISPATCHED}
     */
    public static GradingJob dispatched(final long jobId, final UUID executionId, final Instant dispatchedAt) {
        final GradingJob job = new GradingJob(jobId, executionId, null, 0, 0, null);
        job.transitionTo(GradingJobState.DISPATCHED);
        job.dispatchedAt = dispatchedAt;
        return job;
    }

    /**
     * Factory for a job in DISPATCHED state (HU-2.4-T1).
     *
     * @param jobId internal id assigned by the sequence
     * @param executionId execution being graded
     * @return a new job in {@code DISPATCHED}
     */
    public static GradingJob dispatched(final long jobId, final UUID executionId) {
        return dispatched(jobId, executionId, null);
    }

    /**
     * Factory for a job in RUNNING state (HU-2.4-T2).
     *
     * @param jobId internal id assigned by the sequence
     * @param executionId execution being graded
     * @param claimedAt instant the job was claimed
     * @return a new job in {@code RUNNING}
     */
    public static GradingJob running(final long jobId, final UUID executionId, final Instant claimedAt) {
        final GradingJob job = new GradingJob(jobId, executionId, null, 0, 0, null);
        job.transitionTo(GradingJobState.DISPATCHED);
        job.transitionTo(GradingJobState.RUNNING);
        job.claimedAt = claimedAt;
        return job;
    }

    /**
     * Factory for a job in RUNNING state (HU-2.4-T2).
     *
     * @param jobId internal id assigned by the sequence
     * @param executionId execution being graded
     * @return a new job in {@code RUNNING}
     */
    public static GradingJob running(final long jobId, final UUID executionId) {
        return running(jobId, executionId, null);
    }

    /**
     * The coordinator handed the job to an executor ({@code PENDING -> DISPATCHED}).
     *
     * @param when instant the dispatch was handed out
     * @throws IllegalJobStateException when the job is not PENDING
     */
    public void markDispatched(final Instant when) {
        transitionTo(GradingJobState.DISPATCHED);
        this.dispatchedAt = when;
    }

    /**
     * A run claimed the manifest ({@code DISPATCHED -> RUNNING}, HU-3.1-T2).
     *
     * @param runId identity of the claiming run from the OIDC token
     * @param runAttempt attempt number of that run
     * @param when instant the claim was made
     * @throws IllegalJobStateException when the job is not DISPATCHED
     */
    public void claim(final String runId, final int runAttempt, final Instant when) {
        transitionTo(GradingJobState.RUNNING);
        this.claimedRunId = runId;
        this.claimedRunAttempt = runAttempt;
        this.claimedAt = when;
    }

    /**
     * The result was accepted ({@code RUNNING -> COMPLETED}) via the in-memory path.
     * @param resultJson normalized result JSON, including the agent status
     * @param earned points earned by the submission
     * @param max total points available
     * @param when instant the result was accepted
     * @throws IllegalJobStateException when the job is not RUNNING
     */
    public void acceptResult(final String resultJson, final BigDecimal earned,
                             final BigDecimal max, final Instant when) {
        transitionTo(GradingJobState.COMPLETED);
        this.result = resultJson;
        this.scoreEarned = earned;
        this.scoreMax = max;
        this.completedAt = when;
    }

    /**
     * The infrastructure failed the job and the coordinator gave up
     * ({@code PENDING} or {@code DISPATCHED} -&gt; {@code INFRA_FAILED}).
     *
     * @param when instant the job was given up
     * @throws IllegalJobStateException when the current state forbids it
     */
    public void markInfraFailed(final Instant when) {
        markInfraFailed(when, null);
    }

    /**
     * The infrastructure failed the job with an explicit failure cause
     * ({@code PENDING} or {@code DISPATCHED} -&gt; {@code INFRA_FAILED}).
     *
     * @param when instant the job was given up
     * @param cause technical cause of failure
     * @throws IllegalJobStateException when the current state forbids it
     */
    public void markInfraFailed(final Instant when, final FailureCause cause) {
        markInfraFailed(when, cause, null);
    }

    /**
     * The infrastructure failed the job with a failure cause and a short detail
     * ({@code PENDING} or {@code DISPATCHED} -&gt; {@code INFRA_FAILED}).
     *
     * @param when instant the job was given up
     * @param cause technical cause of failure
     * @param detail short explanation, truncated to {@value #FAILURE_DETAIL_MAX_LENGTH} characters; may be null
     * @throws IllegalJobStateException when the current state forbids it
     */
    public void markInfraFailed(final Instant when, final FailureCause cause, final String detail) {
        transitionTo(GradingJobState.INFRA_FAILED);
        this.completedAt = when;
        this.failureCause = cause;
        this.failureDetail = detail != null && detail.length() > FAILURE_DETAIL_MAX_LENGTH
                ? detail.substring(0, FAILURE_DETAIL_MAX_LENGTH)
                : detail;
    }

    /**
     * The job could not start on its CI and goes to the other one (HU-5.6-T8):
     * {@code DISPATCHED -> PENDING}, or a job that is still PENDING gives up
     * its dispatch retries. Either way the redispatch is counted and the
     * dispatch attempts start over.
     *
     * @throws IllegalJobStateException when the job is neither DISPATCHED nor PENDING
     */
    // The guarded UPDATE clears dispatched_at; the in-memory job mirrors it, and
    // the new dispatch sets a fresh instant, so null is the real "not dispatched".
    @SuppressWarnings("PMD.NullAssignment")
    public void markRedispatched() {
        if (state != GradingJobState.PENDING) {
            transitionTo(GradingJobState.PENDING);
        }
        this.redispatchCount++;
        this.dispatchRetryCount = 0;
        this.dispatchedAt = null;
    }

    /**
     * The running-job watchdog requeued a stalled run once ({@code RUNNING -> PENDING}),
     * consuming the automatic infrastructure retry (V38).
     *
     * @throws IllegalJobStateException when the job is not RUNNING
     */
    public void markRetriedFromRunning() {
        if (state != GradingJobState.RUNNING) {
            throw invalidTransition(GradingJobState.PENDING);
        }
        this.state = GradingJobState.PENDING;
        this.infraRetryCount++;
        this.dispatchRetryCount = 0;
    }

    /**
     * The coordinator closed a running job that outlived its window
     * ({@code RUNNING} -&gt; {@code TIMED_OUT}).
     *
     * @param when instant the timeout fired
     * @throws IllegalJobStateException when the current state forbids it
     */
    public void markTimedOut(final Instant when) {
        transitionTo(GradingJobState.TIMED_OUT);
        this.completedAt = when;
        this.failureCause = FailureCause.RUN_TIMED_OUT;
    }

    /**
     * Restores the owning organization of a persisted job.
     *
     * @param owner organization that owns the job
     * @return this job
     */
    public GradingJob withOrganizationId(final UUID owner) {
        this.organizationId = Objects.requireNonNull(owner, "owner");
        return this;
    }

    /** @return organization that owns the job */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /**
     * Records which CI took the dispatch, so a cancel reaches that same CI.
     *
     * @param kind the CI that took the dispatch, or {@code null} when unknown
     * @return this job
     */
    public GradingJob withExecutorKind(final PipelineTargetKind kind) {
        this.executorKind = kind;
        return this;
    }

    /**
     * Restores the redispatch count of a persisted job (HU-5.6-T8).
     *
     * @param count how many times the job already moved to the other CI
     * @return this job
     */
    public GradingJob withRedispatchCount(final int count) {
        this.redispatchCount = count;
        return this;
    }

    /**
     * Restores the automatic infrastructure retry count of a persisted job (V38).
     *
     * @param count how many automatic infrastructure retries the job already spent
     * @return this job
     */
    public GradingJob withInfraRetryCount(final int count) {
        this.infraRetryCount = count;
        return this;
    }

    /**
     * Restores what the job froze at accept, so dispatch validates against it (HU-12.3-T2).
     *
     * @param profile the profile the job was accepted with
     * @param snapshot the catalog data frozen at accept
     * @return this job
     */
    public GradingJob withFrozenTool(final String profile, final ToolSnapshot snapshot) {
        this.profileId = profile;
        this.toolSnapshot = snapshot;
        return this;
    }

    /**
     * Restores the profile the job was accepted with.
     *
     * @param profile the profile id of the persisted job
     * @return this job
     */
    public GradingJob withProfileId(final String profile) {
        this.profileId = profile;
        return this;
    }

    /**
     * Marks the job as snapshotted without reading the snapshot yet: the loader runs on the first
     * {@link #getToolSnapshot()}, so a damaged snapshot fails only this job, where it is used.
     *
     * @param loader reads the stored snapshot; may throw ToolSnapshotUnreadableException
     * @return this job
     */
    public GradingJob withLazyFrozenTool(final Supplier<ToolSnapshot> loader) {
        this.toolSnapshotLoader = Objects.requireNonNull(loader, "loader");
        return this;
    }

    /**
     * @param stacks stack id by component id, as the dispatch declared them
     * @return this job
     */
    public GradingJob withComponentStacks(final Map<String, String> stacks) {
        this.componentStacks = Map.copyOf(Objects.requireNonNull(stacks, "stacks"));
        return this;
    }

    /**
     * @return the stack id by component id the dispatch declared, empty when it declared none
     */
    public Map<String, String> getComponentStacks() {
        return componentStacks;
    }

    /**
     * @return profile the job was accepted with, or {@code null} when the reader did not load it
     */
    public String getProfileId() {
        return profileId;
    }

    /**
     * @return catalog data frozen at accept, or {@code null} for a legacy row
     * @throws ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshotUnreadableException when a lazily loaded snapshot is damaged
     */
    public ToolSnapshot getToolSnapshot() {
        if (toolSnapshot == null && toolSnapshotLoader != null) {
            toolSnapshot = toolSnapshotLoader.get();
        }
        return toolSnapshot;
    }

    /**
     * @return CI that took the dispatch, or {@code null} when unknown (legacy)
     */
    public PipelineTargetKind getExecutorKind() {
        return executorKind;
    }

    /**
     * @return what to fetch for this job, or {@code null} when not loaded
     */
    public GradingInputs getInputs() {
        return inputs;
    }

    /**
     * @return the dry-run's draft config, or {@code null} for a real job
     */
    public String getDraftConfig() {
        return draftConfig;
    }

    /**
     * @return whether this job is graded with a draft config
     */
    public boolean isDryRun() {
        return draftConfig != null;
    }

    /**
     * @return the download attempts already spent
     */
    public int getRetryCount() {
        return retryCount;
    }

    /**
     * @return the dispatch attempts already spent
     */
    public int getDispatchRetryCount() {
        return dispatchRetryCount;
    }

    /**
     * @return the switches to the other CI already made
     */
    public int getRedispatchCount() {
        return redispatchCount;
    }

    /**
     * @return the automatic infrastructure retries already spent
     */
    public int getInfraRetryCount() {
        return infraRetryCount;
    }

    /**
     * @return the current state
     */
    public GradingJobState getState() {
        return state;
    }

    /**
     * @return the internal job id
     */
    public long getJobId() {
        return jobId;
    }

    /**
     * @return the public execution being graded
     */
    public UUID getExecutionId() {
        return executionId;
    }

    /**
     * @return the run id that claimed the manifest, or {@code null} before the claim
     */
    public String getClaimedRunId() {
        return claimedRunId;
    }

    /**
     * @return the attempt number of the claiming run
     */
    public int getClaimedRunAttempt() {
        return claimedRunAttempt;
    }

    /**
     * Records when the job was created, so the coordinator can cap how long it waits (#545).
     *
     * @param when the {@code created_at} of the row; {@code null} when unknown
     * @return this job
     */
    public GradingJob withCreatedAt(final Instant when) {
        this.createdAt = when;
        return this;
    }

    /**
     * @return when the job was created, or {@code null} when the reader did not load it
     */
    public Instant getCreatedAt() {
        return createdAt;
    }

    /**
     * @return when the coordinator dispatched it, or {@code null} while PENDING
     */
    public Instant getDispatchedAt() {
        return dispatchedAt;
    }

    /**
     * @return when the run claimed the manifest, or {@code null} before the claim
     */
    public Instant getClaimedAt() {
        return claimedAt;
    }

    /**
     * @return when the job reached a terminal state, or {@code null} before it
     */
    public Instant getCompletedAt() {
        return completedAt;
    }

    /**
     * @return the normalized result JSON, or {@code null} before acceptance
     */
    public String getResult() {
        return result;
    }

    /**
     * @return the points earned by the submission, or {@code null} before acceptance
     */
    public BigDecimal getScoreEarned() {
        return scoreEarned;
    }

    /**
     * @return the total points available, or {@code null} before acceptance
     */
    public BigDecimal getScoreMax() {
        return scoreMax;
    }

    /**
     * @return the failure cause when failed, or {@code null}
     */
    public FailureCause getFailureCause() {
        return failureCause;
    }

    /**
     * @return the short infrastructure failure detail, or {@code null}
     */
    public String getFailureDetail() {
        return failureDetail;
    }

    /**
     * Runs the transition table of {@link GradingJobState} before mutating
     * anything, so a rejected edge leaves the job exactly where it was (CA2).
     *
     * @param target the state the job wants to move to
     * @throws IllegalJobStateException when the edge is missing from the table
     */
    private void transitionTo(final GradingJobState target) {
        if (!state.canMoveTo(target)) {
            throw invalidTransition(target);
        }
        this.state = target;
    }

    private IllegalJobStateException invalidTransition(final GradingJobState target) {
        return new IllegalJobStateException(
                "Grading job " + jobId + " cannot move from " + state + " to " + target);
    }
}
