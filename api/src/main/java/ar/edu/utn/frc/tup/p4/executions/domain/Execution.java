package ar.edu.utn.frc.tup.p4.executions.domain;

import java.util.UUID;

/**
 * Execution aggregate root. Starts QUEUED; {@link #createForSource} is the only factory.
 */
public final class Execution {

    /** Execution identifier. */
    private final String id;

    /** Idempotency-Key header. */
    private final String idempotencyKey;

    /** SHA-256 fingerprint of the request. */
    private final String bundleFingerprint;

    /** Chosen profile. */
    private final String profileId;

    /** Student id (opaque). */
    private final String studentId;

    /** Course id (opaque). */
    private final String courseId;

    /** Owning organization resolved from the gateway identity context. */
    private final UUID organizationId;

    /** Request traceparent retained for asynchronous events. */
    private final String traceparent;

    /** Request identifier retained for asynchronous events. */
    private final String requestId;

    /** Current technical state. */
    private final ExecutionStatus status;

    private Execution(String newId, ExecutionIdentity identity, String newBundleFingerprint,
                      ExecutionStatus newStatus) {
        this.id = newId;
        this.idempotencyKey = identity.idempotencyKey();
        this.bundleFingerprint = newBundleFingerprint;
        this.profileId = identity.profileId();
        this.studentId = identity.studentId();
        this.courseId = identity.courseId();
        this.organizationId = identity.organizationId();
        this.traceparent = identity.traceparent();
        this.requestId = identity.requestId();
        this.status = newStatus;
    }

    /** Creates an execution with an explicit owning organization.
     * @param idemKey idempotency key
     * @param profile execution profile
     * @param student student identifier
     * @param course course identifier
     * @param organizationId owning organization
     * @param fingerprint request SHA-256 fingerprint
     * @return the execution in QUEUED state
     */
    public static Execution createForSource(final String idemKey, final String profile, final String student,
                                            final String course, final UUID organizationId,
                                            final String fingerprint) {
        return createForSource(new ExecutionIdentity(idemKey, profile, student, course, organizationId, null, null),
                fingerprint);
    }

    /** Creates an execution with its request identity and correlation captured at admission.
     * @param identity execution identity, organization and request correlation
     * @param fingerprint SHA-256 fingerprint of the accepted request
     * @return the execution in QUEUED state
     */
    public static Execution createForSource(final ExecutionIdentity identity, final String fingerprint) {
        return new Execution(UUID.randomUUID().toString(), identity,
                fingerprint, ExecutionStatus.QUEUED);
    }

    /**
     * @param snapshot los datos ya persistidos de la ejecución
     * @return la ejecución reconstruida (#1778)
     */
    public static Execution reconstitute(ExecutionSnapshot snapshot) {
        return new Execution(snapshot.id(), snapshot.identity(),
                snapshot.bundleFingerprint(), snapshot.status());
    }

    /** @return the id */
    public String getId() {
        return id;
    }

    /** @return the Idempotency-Key header */
    public String getIdempotencyKey() {
        return idempotencyKey;
    }

    /** @return the request fingerprint */
    public String getBundleFingerprint() {
        return bundleFingerprint;
    }

    /** @return the chosen profile */
    public String getProfileId() {
        return profileId;
    }

    /** @return the student id */
    public String getStudentId() {
        return studentId;
    }

    /** @return the course id */
    public String getCourseId() {
        return courseId;
    }

    /** @return the owning organization */
    public UUID getOrganizationId() {
        return organizationId;
    }

    /** @return the W3C traceparent captured when the execution was accepted */
    public String getTraceparent() {
        return traceparent;
    }

    /** @return the request identifier captured when the execution was accepted */
    public String getRequestId() {
        return requestId;
    }

    /** @return the current technical state */
    public ExecutionStatus getStatus() {
        return status;
    }
}
