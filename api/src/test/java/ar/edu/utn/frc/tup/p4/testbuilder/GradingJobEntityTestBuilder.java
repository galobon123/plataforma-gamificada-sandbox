package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Fluent builder for creating {@link GradingJobEntity} JPA test instances.
 */
@SuppressWarnings("PMD.TooManyFields")
public final class GradingJobEntityTestBuilder {

    /** Default job identifier. */
    private static final long DEFAULT_JOB_ID = 101L;

    /** Default attempt id. */
    private static final String DEFAULT_ATTEMPT_ID = "attempt-001";

    /** Default language profile id. */
    private static final String DEFAULT_PROFILE_ID = "java21-junit";

    /** Default runner result JSON. */
    private static final String DEFAULT_RESULT_JSON = "{\"status\":\"PASSED\",\"score\":10.0}";

    /** Length of a SHA-256 hex digest. */
    private static final int SHA256_HEX_CHARS = 64;

    private Long jobId = DEFAULT_JOB_ID;
    private UUID executionId = UUID.randomUUID();
    private String attemptId = DEFAULT_ATTEMPT_ID;
    private String profileId = DEFAULT_PROFILE_ID;
    private GradingInputs inputs = GradingInputsTestBuilder.aGradingInputs().build();
    private String state = "PENDING";
    private Instant createdAt = Instant.now();
    private Instant dispatchedAt;
    private Instant claimedAt;
    private Instant completedAt;
    private Instant retentionUntil;
    private Instant updatedAt = Instant.now();
    private String executorKind;
    private String workflowRunId;
    private String claimedRunId;
    private Integer claimedRunAttempt;
    private byte[] sourceTarball;
    private byte[] testsTarball;
    private String gradingConfig = "{\"suites\":[]}";
    private String result;
    private BigDecimal scoreEarned;
    private BigDecimal scoreMax;
    private boolean dryRun;
    private String runnerImage;

    private GradingJobEntityTestBuilder() {
    }

    /**
     * Entrypoint for builder with PENDING defaults.
     * @return a new builder
     */
    public static GradingJobEntityTestBuilder aGradingJobEntity() {
        return new GradingJobEntityTestBuilder();
    }

    /**
     * Preset for a DISPATCHED entity.
     * @return builder in DISPATCHED state
     */
    public static GradingJobEntityTestBuilder aDispatchedEntity() {
        final GradingJobEntityTestBuilder builder = new GradingJobEntityTestBuilder();
        builder.state = "DISPATCHED";
        builder.dispatchedAt = Instant.now();
        builder.executorKind = "github-actions";
        builder.workflowRunId = "run-12345";
        return builder;
    }

    /**
     * Preset for a RUNNING entity.
     * @return builder in RUNNING state
     */
    public static GradingJobEntityTestBuilder aRunningEntity() {
        final GradingJobEntityTestBuilder builder = aDispatchedEntity();
        builder.state = "RUNNING";
        builder.claimedAt = Instant.now();
        builder.claimedRunId = "run-12345";
        builder.claimedRunAttempt = 1;
        return builder;
    }

    /**
     * Preset for a COMPLETED entity.
     * @return builder in COMPLETED state
     */
    public static GradingJobEntityTestBuilder aCompletedEntity() {
        final GradingJobEntityTestBuilder builder = aRunningEntity();
        builder.state = "COMPLETED";
        builder.completedAt = Instant.now();
        builder.result = DEFAULT_RESULT_JSON;
        builder.scoreEarned = new BigDecimal("10.0");
        builder.scoreMax = new BigDecimal("10.0");
        return builder;
    }

    /**
     * Overrides job id.
     * @param id identifier
     * @return this builder
     */
    public GradingJobEntityTestBuilder withJobId(final Long id) {
        this.jobId = id;
        return this;
    }

    /**
     * Overrides execution id.
     * @param id execution UUID
     * @return this builder
     */
    public GradingJobEntityTestBuilder withExecutionId(final UUID id) {
        this.executionId = id;
        return this;
    }

    /**
     * Overrides attempt id.
     * @param attempt attempt identifier
     * @return this builder
     */
    public GradingJobEntityTestBuilder withAttemptId(final String attempt) {
        this.attemptId = attempt;
        return this;
    }

    /**
     * Overrides profile id.
     * @param profile profile identifier
     * @return this builder
     */
    public GradingJobEntityTestBuilder withProfileId(final String profile) {
        this.profileId = profile;
        return this;
    }

    /**
     * Overrides grading inputs.
     * @param newInputs inputs
     * @return this builder
     */
    public GradingJobEntityTestBuilder withInputs(final GradingInputs newInputs) {
        this.inputs = newInputs;
        return this;
    }

    /**
     * Overrides state string.
     * @param newState state name
     * @return this builder
     */
    public GradingJobEntityTestBuilder withState(final String newState) {
        this.state = newState;
        return this;
    }

    /**
     * Overrides workflow run id.
     * @param runId workflow run id
     * @return this builder
     */
    public GradingJobEntityTestBuilder withWorkflowRunId(final String runId) {
        this.workflowRunId = runId;
        return this;
    }

    /**
     * Overrides claimed run details.
     * @param runId claimed run id
     * @param attempt claimed attempt
     * @return this builder
     */
    public GradingJobEntityTestBuilder withClaim(final String runId, final Integer attempt) {
        this.claimedRunId = runId;
        this.claimedRunAttempt = attempt;
        return this;
    }

    /**
     * Overrides tarball payloads.
     * @param source source tarball bytes
     * @param tests tests tarball bytes
     * @return this builder
     */
    public GradingJobEntityTestBuilder withTarballs(final byte[] source, final byte[] tests) {
        this.sourceTarball = source == null ? null : source.clone();
        this.testsTarball = tests == null ? null : tests.clone();
        return this;
    }

    /**
     * Overrides scores.
     * @param earned score earned
     * @param max score max
     * @return this builder
     */
    public GradingJobEntityTestBuilder withScores(final BigDecimal earned, final BigDecimal max) {
        this.scoreEarned = earned;
        this.scoreMax = max;
        return this;
    }

    /**
     * Marks whether the entity represents a dry-run job (V24, HU-9.2-T1).
     * @param newDryRun true for dry-run, false for real submission
     * @return this builder
     */
    public GradingJobEntityTestBuilder withDryRun(final boolean newDryRun) {
        this.dryRun = newDryRun;
        return this;
    }

    /**
     * Sets the runner image pinned digest.
     * @param image pinned image
     * @return this builder
     */
    public GradingJobEntityTestBuilder withRunnerImage(final String image) {
        this.runnerImage = image;
        return this;
    }

    /**
     * Builds and populates the {@link GradingJobEntity}.
     * @return populated entity instance
     */
    public GradingJobEntity build() {
        final GradingJobEntity entity = GradingJobEntity.pending(
                executionId,
                attemptId,
                profileId,
                inputs,
                1L,
                TestOrganizationIds.ORGANIZATION_ID
        );
        ReflectionTestUtils.setField(entity, "jobId", jobId);
        ReflectionTestUtils.setField(entity, "state", state);
        ReflectionTestUtils.setField(entity, "createdAt", createdAt);
        ReflectionTestUtils.setField(entity, "dispatchedAt", dispatchedAt);
        ReflectionTestUtils.setField(entity, "claimedAt", claimedAt);
        ReflectionTestUtils.setField(entity, "completedAt", completedAt);
        ReflectionTestUtils.setField(entity, "retentionUntil", retentionUntil);
        ReflectionTestUtils.setField(entity, "updatedAt", updatedAt);
        ReflectionTestUtils.setField(entity, "executorKind", executorKind);
        ReflectionTestUtils.setField(entity, "workflowRunId", workflowRunId);
        ReflectionTestUtils.setField(entity, "claimedRunId", claimedRunId);
        ReflectionTestUtils.setField(entity, "claimedRunAttempt", claimedRunAttempt);
        ReflectionTestUtils.setField(entity, "sourceTarball", sourceTarball);
        ReflectionTestUtils.setField(entity, "testsTarball", testsTarball);
        ReflectionTestUtils.setField(entity, "gradingConfig", gradingConfig);
        ReflectionTestUtils.setField(entity, "result", result);
        ReflectionTestUtils.setField(entity, "scoreEarned", scoreEarned);
        ReflectionTestUtils.setField(entity, "scoreMax", scoreMax);
        ReflectionTestUtils.setField(entity, "dryRun", dryRun);
        ReflectionTestUtils.setField(entity, "runnerImage", runnerImage);
        ReflectionTestUtils.setField(entity, "draftConfig", dryRun ? "{}" : null);
        ReflectionTestUtils.setField(entity, "configSha256",
                dryRun ? "a".repeat(SHA256_HEX_CHARS) : null);
        return entity;
    }
}
