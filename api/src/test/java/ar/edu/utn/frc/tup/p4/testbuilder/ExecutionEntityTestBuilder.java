package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.ExecutionEntity;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.UUID;

/**
 * Fluent builder for creating {@link ExecutionEntity} JPA test instances.
 */
public final class ExecutionEntityTestBuilder {

    /** Default idempotency key. */
    private static final String DEFAULT_IDEMPOTENCY_KEY = "idem-ent-001";

    /** Default SHA-256 fingerprint. */
    private static final String DEFAULT_FINGERPRINT = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    /** Default profile id. */
    private static final String DEFAULT_PROFILE_ID = "java21-junit";

    /** Default student id. */
    private static final String DEFAULT_STUDENT_ID = "student-12345";

    /** Default course id. */
    private static final String DEFAULT_COURSE_ID = "course-prog4";

    private UUID id = UUID.randomUUID();
    private String idempotencyKey = DEFAULT_IDEMPOTENCY_KEY;
    private String requestFingerprint = DEFAULT_FINGERPRINT;
    private String profileId = DEFAULT_PROFILE_ID;
    private String studentId = DEFAULT_STUDENT_ID;
    private String courseId = DEFAULT_COURSE_ID;
    private String status = "QUEUED";
    private Instant createdAt = Instant.now();
    private String stdout;
    private String stderr;
    private String reports;
    private Integer toolExitCode;

    private ExecutionEntityTestBuilder() {
    }

    /**
     * Entrypoint for builder with QUEUED defaults.
     * @return a new builder
     */
    public static ExecutionEntityTestBuilder anExecutionEntity() {
        return new ExecutionEntityTestBuilder();
    }

    /**
     * Preset for a terminal COMPLETED entity.
     * @return builder in COMPLETED status
     */
    public static ExecutionEntityTestBuilder aCompletedEntity() {
        final ExecutionEntityTestBuilder builder = new ExecutionEntityTestBuilder();
        builder.status = "COMPLETED";
        builder.toolExitCode = 0;
        builder.stdout = "Execution completed successfully";
        builder.reports = "[]";
        return builder;
    }

    /**
     * Preset for a terminal INTERNAL_ERROR entity.
     * @return builder in INTERNAL_ERROR status
     */
    public static ExecutionEntityTestBuilder anInternalErrorEntity() {
        final ExecutionEntityTestBuilder builder = new ExecutionEntityTestBuilder();
        builder.status = "INTERNAL_ERROR";
        builder.toolExitCode = 1;
        builder.stderr = "Execution failed with exit code 1";
        builder.reports = "[]";
        return builder;
    }

    /**
     * Overrides execution UUID.
     * @param entityId execution id
     * @return this builder
     */
    public ExecutionEntityTestBuilder withId(final UUID entityId) {
        this.id = entityId;
        return this;
    }

    /**
     * Overrides idempotency key.
     * @param key idempotency key
     * @return this builder
     */
    public ExecutionEntityTestBuilder withIdempotencyKey(final String key) {
        this.idempotencyKey = key;
        return this;
    }

    /**
     * Overrides request fingerprint.
     * @param fingerprint SHA-256 fingerprint
     * @return this builder
     */
    public ExecutionEntityTestBuilder withFingerprint(final String fingerprint) {
        this.requestFingerprint = fingerprint;
        return this;
    }

    /**
     * Overrides profile id.
     * @param profile profile identifier
     * @return this builder
     */
    public ExecutionEntityTestBuilder withProfileId(final String profile) {
        this.profileId = profile;
        return this;
    }

    /**
     * Overrides student identifier.
     * @param student student identifier
     * @return this builder
     */
    public ExecutionEntityTestBuilder withStudentId(final String student) {
        this.studentId = student;
        return this;
    }

    /**
     * Overrides student and course correlation.
     * @param student student identifier
     * @param course course identifier
     * @return this builder
     */
    public ExecutionEntityTestBuilder withCorrelation(final String student, final String course) {
        this.studentId = student;
        this.courseId = course;
        return this;
    }

    /**
     * Overrides course identifier.
     * @param course course identifier
     * @return this builder
     */
    public ExecutionEntityTestBuilder withCourseId(final String course) {
        this.courseId = course;
        return this;
    }

    /**
     * Overrides technical status using enum.
     * @param targetStatus status enum
     * @return this builder
     */
    public ExecutionEntityTestBuilder withStatus(final ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus targetStatus) {
        this.status = targetStatus != null ? targetStatus.name() : null;
        return this;
    }

    /**
     * Overrides technical status string.
     * @param targetStatus status string
     * @return this builder
     */
    public ExecutionEntityTestBuilder withStatus(final String targetStatus) {
        this.status = targetStatus;
        return this;
    }

    /**
     * Overrides tool execution outputs.
     * @param exitCode tool exit code
     * @param out standard output
     * @param err standard error
     * @return this builder
     */
    public ExecutionEntityTestBuilder withOutputs(final Integer exitCode, final String out, final String err) {
        this.toolExitCode = exitCode;
        this.stdout = out;
        this.stderr = err;
        return this;
    }

    /**
     * Overrides JSON reports payload.
     * @param reportsJson JSON array of reports
     * @return this builder
     */
    public ExecutionEntityTestBuilder withReports(final String reportsJson) {
        this.reports = reportsJson;
        return this;
    }

    /**
     * Builds and populates the {@link ExecutionEntity}.
     * @return populated entity
     */
    public ExecutionEntity build() {
        final Execution execution = ExecutionTestBuilder.anExecution()
                .withId(id.toString())
                .withIdempotencyKey(idempotencyKey)
                .withFingerprint(requestFingerprint)
                .withProfileId(profileId)
                .withStudentId(studentId)
                .withCourseId(courseId)
                .build();
        final ExecutionEntity entity = ExecutionEntity.fromDomain(execution);
        entity.setStatus(status);
        entity.setStdout(stdout);
        entity.setStderr(stderr);
        entity.setReports(reports);
        entity.setToolExitCode(toolExitCode);
        ReflectionTestUtils.setField(entity, "createdAt", createdAt);
        return entity;
    }
}
