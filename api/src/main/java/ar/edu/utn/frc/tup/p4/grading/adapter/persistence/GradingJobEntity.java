package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunDraft;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicationIdentity;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshotUnreadableException;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * JPA row of the grading_job table (V13, HU-2.1-T1). It carries every column,
 * but the entity is only ever <em>inserted</em> through JPA (the {@code pending}
 * factories); the input columns ({@code source_repo}, {@code tests_repo},
 * {@code profile_id}, ...) are written here once at insert and then left alone,
 * because T2, T3 and HU-2.2 only move state, claim and result. Every later
 * change goes through the native UPDATEs of {@link GradingJobRepository}.
 * <p>{@code created_at} / {@code updated_at} keep V13's DEFAULT; the repository
 * stamps {@code updated_at = now()} on each UPDATE (issue #462), so the column
 * is the last touch of the row, not a second {@code created_at}.</p>
 */
@Entity
@Table(name = "grading_job")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GradingJobEntity {

    /** Maximum length of {@code attempt_id} (V13). */
    private static final int ATTEMPT_ID_LENGTH = 100;

    /** Maximum length of {@code source_repo} and {@code tests_repo} (V13). */
    private static final int REPO_LENGTH = 200;

    /** Length of commit SHA-1 hex (40 chars). */
    private static final int SHA_LENGTH = 40;

    /** Maximum length of {@code tests_path} (V13). */
    private static final int TESTS_PATH_LENGTH = 500;

    /** Maximum length of {@code profile_id} (V13). */
    private static final int PROFILE_ID_LENGTH = 50;

    /** Maximum length of state/executor_kind columns (V13). */
    private static final int SMALL_LENGTH = 20;

    /** Maximum length of run-related identifiers (V13). */
    private static final int RUN_ID_LENGTH = 100;

    /** Length of a SHA-256 in lowercase hex ({@code config_sha256}, V24). */
    private static final int SHA256_LENGTH = 64;

    /** Maximum length of {@code requested_by} (V24). */
    private static final int REQUESTED_BY_LENGTH = 100;

    /** Length of {@code evaluation_ref} (V43). */
    private static final int EVALUATION_REF_LENGTH = 100;

    /** Maximum length of {@code runner_image} (V33, issue #396). */
    private static final int RUNNER_IMAGE_LENGTH = 300;

    /** Maximum length of {@code failure_cause} (V41, HU-12.1-T2). */
    private static final int FAILURE_CAUSE_LENGTH = 50;
    /** Maximum length of {@code failure_detail} (V55). */
    private static final int FAILURE_DETAIL_LENGTH = 500;

    /** Internal job id ({@code job_id} BIGSERIAL, V13). */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long jobId;

    /** Public execution this job grades; one job per execution (V13). */
    @Column(name = "execution_id", nullable = false, unique = true)
    private UUID executionId;

    /** Owning organization shared with the parent execution. */
    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    /** Attempt identifier of the request (contract HU-1.1, E1). */
    @Column(name = "attempt_id", nullable = false, length = ATTEMPT_ID_LENGTH)
    private String attemptId;

    /** Student repository as owner/name (V13). */
    @Column(name = "source_repo", nullable = false, length = REPO_LENGTH)
    private String sourceRepo;

    /** Student commit sha (V13). */
    @Column(name = "source_sha", nullable = false, length = SHA_LENGTH)
    private String sourceSha;

    /** Private tests repository as owner/name (V13). */
    @Column(name = "tests_repo", nullable = false, length = REPO_LENGTH)
    private String testsRepo;

    /** Tests commit sha (V13). */
    @Column(name = "tests_sha", nullable = false, length = SHA_LENGTH)
    private String testsSha;

    /** Relative path inside the private tests repo (V13). */
    @Column(name = "tests_path", nullable = false, length = TESTS_PATH_LENGTH)
    private String testsPath;

    /** Language profile identifier (V13). */
    @Column(name = "profile_id", nullable = false, length = PROFILE_ID_LENGTH)
    private String profileId;

    /** Current state of the machine (V13 CHECK allows the six states). */
    @Column(name = "state", nullable = false, length = SMALL_LENGTH)
    private String state;

    /**
     * When the row was inserted (V13 {@code DEFAULT CURRENT_TIMESTAMP});
     * read-only for Hibernate, the database fills it.
     */
    @Column(name = "created_at", nullable = false, insertable = false, updatable = false,
            columnDefinition = "TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP")
    private Instant createdAt;

    /** When the coordinator dispatched it; null while PENDING. */
    @Column(name = "dispatched_at")
    private Instant dispatchedAt;

    /** When the claiming run took the manifest; null while DISPATCHED. */
    @Column(name = "claimed_at")
    private Instant claimedAt;

    /** When the job reached a terminal state; null until then. */
    @Column(name = "completed_at")
    private Instant completedAt;

    /** When the row and its tarballs become purgeable. */
    @Column(name = "retention_until")
    private Instant retentionUntil;

    /**
     * Last touch of the row (V13 {@code DEFAULT CURRENT_TIMESTAMP} at insert);
     * read-only for Hibernate, the native UPDATEs of {@link GradingJobRepository}
     * stamp it with the database clock (issue #462).
     */
    @Column(name = "updated_at", nullable = false, insertable = false, updatable = false,
            columnDefinition = "TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP")
    private Instant updatedAt;

    /** Execution target the job was created for (V27, HU-10.2-T1). */
    @Column(name = "pipeline_target_id", nullable = false)
    private Long pipelineTargetId;

    /** Switches to the other CI already made (HU-5.6-T8); written only by guarded UPDATEs. */
    @Column(name = "redispatch_count", nullable = false, insertable = false, updatable = false,
            columnDefinition = "INTEGER NOT NULL DEFAULT 0")
    private int redispatchCount;

    /** PipelineTargetKind that took the dispatch (HU-2.2-T1). */
    @Column(name = "executor_kind", length = SMALL_LENGTH)
    private String executorKind;

    /** Runner image used for grading pinned by SHA-256 digest (V33, issue #396). */
    @Column(name = "runner_image", length = RUNNER_IMAGE_LENGTH)
    private String runnerImage;

    /** Receipt of the dispatch; null when the CI API answered without an id. */
    @Column(name = "workflow_run_id", length = RUN_ID_LENGTH)
    private String workflowRunId;

    /** Run id that won the manifest; the claim guard of HU-2.1-T3. */
    @Column(name = "claimed_run_id", length = RUN_ID_LENGTH)
    private String claimedRunId;

    /** Attempt of the run that won the manifest. */
    @Column(name = "claimed_run_attempt")
    private Integer claimedRunAttempt;

    /** Tarball of the submission; downloaded while the job is PENDING. */
    @Column(name = "source_tarball")
    private byte[] sourceTarball;

    /** Tarball of the private tests; downloaded while the job is PENDING. */
    @Column(name = "tests_tarball")
    private byte[] testsTarball;

    /** grading.yml read from the tests tarball. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "grading_config")
    private String gradingConfig;

    /** Normalized result JSON, including the status reported by the agent. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "result")
    private String result;

    /** Points earned by the submission (NUMERIC without scale, V13). */
    @Column(name = "score_earned")
    private BigDecimal scoreEarned;

    /** Total points available (NUMERIC without scale, V13). */
    @Column(name = "score_max")
    private BigDecimal scoreMax;

    /** Whether this row is a teacher's dry-run, not a real grading (V24, HU-9.2-T1). */
    @Column(name = "is_dry_run", nullable = false, columnDefinition = "BOOLEAN NOT NULL DEFAULT FALSE")
    private boolean dryRun;

    /** Draft grading config as received; only dry-runs carry it (V24). */
    @Column(name = "draft_config")
    private String draftConfig;

    /** Lowercase hex SHA-256 of the UTF-8 bytes of the draft; only dry-runs (V24). */
    @Column(name = "config_sha256", length = SHA256_LENGTH)
    private String configSha256;

    /** {@code X-User-Id} of the teacher who requested the dry-run, for audit (V24). */
    @Column(name = "requested_by", length = REQUESTED_BY_LENGTH)
    private String requestedBy;

    /** Opaque reference of the run on the submission; {@code null} when the request carried none (V43). */
    @Column(name = "evaluation_ref", length = EVALUATION_REF_LENGTH)
    private String evaluationRef;

    /** Practical {@code publication_id} graded by this job; {@code null} when the request carried none (V51). */
    @Column(name = "publication_id", length = PublicationIdentity.ID_LENGTH, updatable = false)
    private String publicationId;

    /** Practical {@code publication_revision} of that publication; set together with the id (V51). */
    @Column(name = "publication_revision", length = PublicationIdentity.REVISION_LENGTH, updatable = false)
    private String publicationRevision;

    /** Technical failure cause code when INFRA_FAILED or TIMED_OUT (HU-12.1-T2). */
    @Column(name = "failure_cause", length = FAILURE_CAUSE_LENGTH)
    private String failureCause;

    /** Short infrastructure failure detail (V55); null when none was recorded. */
    @Column(name = "failure_detail", length = FAILURE_DETAIL_LENGTH)
    private String failureDetail;

    /** Stack id by component id of Practical's frozen composition (V52); null when the request declared none. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "component_stacks", updatable = false)
    private Map<String, String> componentStacks;

    /** Catalog data frozen when the job was accepted; null for legacy rows (V44, HU-12.3-T2). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "tool_snapshot")
    @Getter(AccessLevel.NONE)
    private ToolSnapshotJson frozenTool;

    /** Catalog data frozen per component at dispatch (V56, #725 PR-5b); null for a job with no such component. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "component_tool_snapshots")
    @Getter(AccessLevel.NONE)
    private Map<String, ToolSnapshotJson> frozenComponentTools;

    /**
     * Frozen catalog data of this job.
     *
     * @return the snapshot, or null for a row accepted before V44
     */
    public ToolSnapshot toolSnapshot() {
        return frozenTool == null ? null : frozenTool.toDomain();
    }

    /**
     * Freezes the catalog data on this still unsaved job. The image also fills
     * {@code runner_image}, which keeps feeding the completion event.
     *
     * @param snapshot image, tool version and limits of the profile at accept time
     */
    public void freezeToolSnapshot(final ToolSnapshot snapshot) {
        this.frozenTool = ToolSnapshotJson.from(snapshot);
        this.runnerImage = snapshot.image();
    }

    /**
     * Catalog data frozen per component, for a selected component whose own stack runs a different grading
     * profile than the job's. A component absent here reuses the job's own {@link #toolSnapshot()}.
     *
     * @return the per-component snapshots, empty when none needed freezing
     */
    public Map<String, ToolSnapshot> componentToolSnapshots() {
        if (frozenComponentTools == null) {
            return Map.of();
        }
        final Map<String, ToolSnapshot> snapshots = new LinkedHashMap<>();
        frozenComponentTools.forEach((id, snapshot) -> snapshots.put(id, snapshot.toDomain()));
        return snapshots;
    }

    /**
     * JSON shape of {@code tool_snapshot}.
     *
     * @param image runner image pinned by sha256
     * @param toolVersion tool version; may be null
     * @param cpus CPU allocation
     * @param pids process limit
     * @param timeoutSec default timeout in seconds
     * @param memoryMb default memory in MB
     * @param maxTimeoutSec maximum timeout of a grading.yml, in seconds
     * @param maxMemoryMb maximum memory of a grading.yml, in MB
     * @param selectorSyntax selector syntax of the profile; absent in a snapshot frozen before it was recorded
     */
    public record ToolSnapshotJson(
            // Every key but tool_version is required and boxed: a missing key must fail loudly, never default
            // to 0 or null. tool_version stays optional because the catalog value is nullable.
            @JsonProperty(value = "image", required = true) String image,
            @JsonProperty("tool_version") String toolVersion,
            @JsonProperty(value = "cpus", required = true) BigDecimal cpus,
            @JsonProperty(value = "pids", required = true) Integer pids,
            @JsonProperty(value = "timeout_sec", required = true) Integer timeoutSec,
            @JsonProperty(value = "memory_mb", required = true) Integer memoryMb,
            @JsonProperty(value = "max_timeout_sec", required = true) Integer maxTimeoutSec,
            @JsonProperty(value = "max_memory_mb", required = true) Integer maxMemoryMb,
            @JsonProperty("selector_syntax") String selectorSyntax) {

        /** Reads the column text back, outside Hibernate. */
        private static final ObjectMapper READER = new ObjectMapper();

        static ToolSnapshotJson from(final ToolSnapshot snapshot) {
            return new ToolSnapshotJson(snapshot.image(), snapshot.toolVersion(), snapshot.cpus(),
                    snapshot.pids(), snapshot.timeoutSec(), snapshot.memoryMb(), snapshot.maxTimeoutSec(),
                    snapshot.maxMemoryMb(), snapshot.selectorSyntax());
        }

        /**
         * Writes a snapshot in the shape of the {@code tool_snapshot} column, outside Hibernate.
         *
         * @param snapshot the frozen catalog data
         * @return its JSON text
         */
        public static String toJson(final ToolSnapshot snapshot) {
            try {
                return READER.writeValueAsString(from(snapshot));
            } catch (final JsonProcessingException ex) {
                throw new IllegalStateException("tool snapshot cannot be written as JSON", ex);
            }
        }

        /**
         * Reads the {@code tool_snapshot} column as text.
         *
         * @param json the column cast to text
         * @return the domain snapshot
         * @throws ToolSnapshotUnreadableException when the JSON is malformed or lacks a required key
         */
        public static ToolSnapshot parse(final String json) {
            try {
                return READER.readValue(json, ToolSnapshotJson.class).toDomain();
            } catch (final JsonProcessingException ex) {
                throw new ToolSnapshotUnreadableException(
                        "grading_job.tool_snapshot is unreadable: " + ex.getOriginalMessage(), ex);
            }
        }

        /**
         * @return the domain snapshot with the same values
         * @throws ToolSnapshotUnreadableException when a required value is null
         */
        public ToolSnapshot toDomain() {
            return new ToolSnapshot(required(image, "image"), toolVersion, required(cpus, "cpus"),
                    required(pids, "pids"), required(timeoutSec, "timeout_sec"), required(memoryMb, "memory_mb"),
                    required(maxTimeoutSec, "max_timeout_sec"), required(maxMemoryMb, "max_memory_mb"),
                    selectorSyntax);
        }

        private static <T> T required(final T value, final String key) {
            if (value == null) {
                throw new ToolSnapshotUnreadableException(
                        "grading_job.tool_snapshot is unreadable: '" + key + "' is null");
            }
            return value;
        }
    }

    /** Builds a PENDING job with its owning organization.
     * @param executionId public execution identifier
     * @param attemptId student attempt identifier
     * @param profileId execution profile
     * @param inputs source and test references
     * @param pipelineTargetId target assigned at creation
     * @param organizationId owning organization
     * @return unsaved PENDING job
     */
    public static GradingJobEntity pending(final UUID executionId, final String attemptId,
                                           final String profileId, final GradingInputs inputs,
                                           final long pipelineTargetId, final UUID organizationId) {
        Objects.requireNonNull(organizationId, "organizationId");
        final GradingJobEntity job = new GradingJobEntity();
        job.executionId = executionId;
        job.organizationId = organizationId;
        job.attemptId = attemptId;
        job.profileId = profileId;
        job.sourceRepo = inputs.source().repo();
        job.sourceSha = inputs.source().sha();
        job.testsRepo = inputs.tests().repo();
        job.testsSha = inputs.tests().sha();
        job.testsPath = inputs.testsPath();
        job.state = "PENDING";
        job.pipelineTargetId = pipelineTargetId;
        return job;
    }

    /**
    /** Builds a PENDING job for an {@code evaluation_ref} with its owning organization.
     * @param executionId public execution identifier
     * @param attemptId student attempt identifier
     * @param profileId execution profile
     * @param inputs source and test references
     * @param pipelineTargetId target assigned at creation
     * @param evaluationRef opaque reference of the run on the submission
     * @param organizationId owning organization
     * @return unsaved PENDING job
     */
    public static GradingJobEntity pending(final UUID executionId, final String attemptId,
                                           final String profileId, final GradingInputs inputs,
                                           final long pipelineTargetId, final String evaluationRef,
                                           final UUID organizationId) {
        final GradingJobEntity job = pending(executionId, attemptId, profileId, inputs, pipelineTargetId,
                organizationId);
        job.evaluationRef = evaluationRef;
        return job;
    }

    /**
     * Records on an unsaved job the Practical publication it grades; both columns are {@code updatable = false}, so
     * this only takes effect before the first save.
     *
     * @param publication {@code publication_id} and {@code publication_revision} of Practical
     * @return this job
     */
    GradingJobEntity withPublication(final PublicationIdentity publication) {
        this.publicationId = publication.publicationId();
        this.publicationRevision = publication.publicationRevision();
        return this;
    }

    /**
     * Records on an unsaved job the component stacks its request declared; the column is {@code updatable = false},
     * so this only takes effect before the first save. An empty map keeps the column NULL.
     *
     * @param stacks stack id by component id
     * @return this job
     */
    @SuppressWarnings("PMD.NullAssignment") // an empty map must keep the column NULL
    GradingJobEntity withComponentStacks(final Map<String, String> stacks) {
        this.componentStacks = stacks.isEmpty() ? null : Map.copyOf(stacks);
        return this;
    }

    /** Builds a PENDING dry-run using the validated draft and owning organization.
     * @param draft validated dry-run request and organization
     * @param pipelineTargetId target assigned at creation
     * @return unsaved PENDING dry-run job
     */
    public static GradingJobEntity pendingDryRun(final DryRunDraft draft, final long pipelineTargetId) {
        final GradingJobEntity job = pending(draft.dryRunId(), draft.dryRunId().toString(), draft.profileId(),
                draft.inputs(), pipelineTargetId, draft.organizationId());
        job.dryRun = true;
        job.draftConfig = draft.draftConfig();
        job.configSha256 = draft.configSha256();
        job.requestedBy = draft.requestedBy();
        return job;
    }
}
