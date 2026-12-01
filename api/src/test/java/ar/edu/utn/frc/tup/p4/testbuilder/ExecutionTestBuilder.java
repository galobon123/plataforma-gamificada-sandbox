package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionIdentity;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionSnapshot;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;

import java.util.UUID;

/**
 * Fluent builder for creating {@link Execution} domain aggregate roots.
 */
public final class ExecutionTestBuilder {

    /** Default idempotency key. */
    private static final String DEFAULT_IDEMPOTENCY_KEY = "idem-key-001";

    /** Default profile id. */
    private static final String DEFAULT_PROFILE_ID = "java21-junit";

    /** Default student id. */
    private static final String DEFAULT_STUDENT_ID = "student-12345";

    /** Default course id. */
    private static final String DEFAULT_COURSE_ID = "course-prog4";

    /** Default SHA-256 fingerprint. */
    private static final String DEFAULT_FINGERPRINT = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";

    private String id = UUID.randomUUID().toString();
    private String idempotencyKey = DEFAULT_IDEMPOTENCY_KEY;
    private String profileId = DEFAULT_PROFILE_ID;
    private String studentId = DEFAULT_STUDENT_ID;
    private String courseId = DEFAULT_COURSE_ID;
    private String bundleFingerprint = DEFAULT_FINGERPRINT;
    private ExecutionStatus status = ExecutionStatus.QUEUED;

    private ExecutionTestBuilder() {
    }

    /**
     * Entrypoint for builder with QUEUED defaults.
     * @return a new builder
     */
    public static ExecutionTestBuilder anExecution() {
        return new ExecutionTestBuilder();
    }

    /**
     * Preset for a RUNNING execution.
     * @return builder in RUNNING status
     */
    public static ExecutionTestBuilder aRunningExecution() {
        return new ExecutionTestBuilder().withStatus(ExecutionStatus.RUNNING);
    }

    /**
     * Preset for a COMPLETED execution.
     * @return builder in COMPLETED status
     */
    public static ExecutionTestBuilder aCompletedExecution() {
        return new ExecutionTestBuilder().withStatus(ExecutionStatus.COMPLETED);
    }

    /**
     * Preset for a TIMEOUT execution.
     * @return builder in TIMEOUT status
     */
    public static ExecutionTestBuilder aTimedOutExecution() {
        return new ExecutionTestBuilder().withStatus(ExecutionStatus.TIMEOUT);
    }

    /**
     * Overrides execution id.
     * @param executionId UUID string
     * @return this builder
     */
    public ExecutionTestBuilder withId(final String executionId) {
        this.id = executionId;
        return this;
    }

    /**
     * Overrides idempotency key.
     * @param key idempotency key header
     * @return this builder
     */
    public ExecutionTestBuilder withIdempotencyKey(final String key) {
        this.idempotencyKey = key;
        return this;
    }

    /**
     * Overrides profile id.
     * @param profile profile identifier
     * @return this builder
     */
    public ExecutionTestBuilder withProfileId(final String profile) {
        this.profileId = profile;
        return this;
    }

    /**
     * Overrides student id.
     * @param student student identifier
     * @return this builder
     */
    public ExecutionTestBuilder withStudentId(final String student) {
        this.studentId = student;
        return this;
    }

    /**
     * Overrides course id.
     * @param course course identifier
     * @return this builder
     */
    public ExecutionTestBuilder withCourseId(final String course) {
        this.courseId = course;
        return this;
    }

    /**
     * Overrides request fingerprint.
     * @param fingerprint SHA-256 fingerprint
     * @return this builder
     */
    public ExecutionTestBuilder withFingerprint(final String fingerprint) {
        this.bundleFingerprint = fingerprint;
        return this;
    }

    /**
     * Overrides technical status.
     * @param targetStatus target execution status
     * @return this builder
     */
    public ExecutionTestBuilder withStatus(final ExecutionStatus targetStatus) {
        this.status = targetStatus;
        return this;
    }

    /**
     * Constructs the {@link Execution} aggregate instance.
     * @return configured execution
     */
    public Execution build() {
        final ExecutionIdentity identity = new ExecutionIdentity(
                idempotencyKey,
                profileId,
                studentId,
                courseId,
                TestOrganizationIds.ORGANIZATION_ID,
                null,
                null
        );
        final ExecutionSnapshot snapshot = new ExecutionSnapshot(id, identity, bundleFingerprint, status);
        return Execution.reconstitute(snapshot);
    }
}
