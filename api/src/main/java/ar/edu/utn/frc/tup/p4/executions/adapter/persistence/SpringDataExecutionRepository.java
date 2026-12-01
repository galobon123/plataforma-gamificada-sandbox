package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for {@link ExecutionEntity}.
 */
public interface SpringDataExecutionRepository extends JpaRepository<ExecutionEntity, UUID> {

    /** Nombre del bind param del alumno, repetido en varias queries. */
    String STUDENT_ID_PARAM = "studentId";

    /** Shared SQL fragments of the in-flight submission queries. */
    String IN_FLIGHT_FROM = "FROM grading_job j ";
    /** Join of a job with its execution. */
    String IN_FLIGHT_JOIN = "JOIN executions e ON e.id = j.execution_id ";
    /** Job states that count as in flight. */
    String IN_FLIGHT_STATES = "  AND j.state IN ('PENDING', 'DISPATCHED', 'RUNNING') ";
    /** Dry runs never count as in flight. */
    String IN_FLIGHT_NOT_DRY_RUN = "  AND NOT j.is_dry_run";

    /**
     * @param status technical state to count
     * @return number of executions currently in that state
     */
    long countByStatus(String status);

    /**
     * @param idempotencyKey idempotency key
     * @return execution associated to the key, if any
     */
    Optional<ExecutionEntity> findByIdempotencyKey(String idempotencyKey);

    /** Finds an execution by key within its owning organization.
     * @param organizationId organization scope
     * @param idempotencyKey unique key inside that scope
     * @return matching execution, if present
     */
    Optional<ExecutionEntity> findByOrganizationIdAndIdempotencyKey(UUID organizationId, String idempotencyKey);

    /** Finds an execution by identifier within its owning organization.
     * @param id execution identifier
     * @param organizationId organization scope
     * @return matching execution, if present
     */
    Optional<ExecutionEntity> findByIdAndOrganizationId(UUID id, UUID organizationId);

    /** Counts matching in-flight executions within an organization.
     * @param organizationId owning organization
     * @param studentId student identifier
     * @param statuses in-flight states
     * @return number of matching executions
     */
    long countByOrganizationIdAndStudentIdAndStatusIn(UUID organizationId, String studentId,
                                                       Collection<String> statuses);

    /**
     * Atomic insertion with ON CONFLICT DO NOTHING.
     *
     * @param execution execution entity with organization and request context
     * @return 1 if inserted, 0 if already existed
     */
    @Modifying
    @Transactional
    @Query(value = "INSERT INTO executions (id, organization_id, traceparent, request_id, idempotency_key, "
            + "request_fingerprint, profile_id, student_id, course_id, status) "
            + "VALUES (:#{#execution.id}, :#{#execution.organizationId}, :#{#execution.traceparent}, "
            + ":#{#execution.requestId}, :#{#execution.idempotencyKey}, :#{#execution.requestFingerprint}, "
            + ":#{#execution.profileId}, :#{#execution.studentId}, :#{#execution.courseId}, :#{#execution.status}) "
            + "ON CONFLICT (organization_id, idempotency_key) DO NOTHING", nativeQuery = true)
    int insertIfAbsent(@Param("execution") ExecutionEntity execution);

    /**
     * Acquires a transaction-scoped Postgres advisory lock, released only at
     * commit or rollback, so the queue-depth check-then-insert running later
     * in the same transaction can't race with another request doing the same
     * (PR #66 review: {@code countByStatus} + {@code insertIfAbsent} were two
     * separate statements under READ COMMITTED, so concurrent requests could
     * all read the same count and all insert, overshooting the configured
     * {@code app.execution.max-queue-depth}).
     *
     * @param lockKey fixed key shared by every queue-depth check
     */
    @Query(value = "SELECT pg_advisory_xact_lock(:lockKey)", nativeQuery = true)
    void acquireQueueDepthLock(@Param("lockKey") long lockKey);

    /** Serializes one student's concurrent admission checks inside an organization (PR #213 review): the
     * count and the insert are two statements under READ COMMITTED, so without this transaction-scoped
     * advisory lock concurrent requests of the same student could all read the same count and all insert.
     * A hash collision between keys only adds spurious serialization, never incorrectness.
     * @param organizationId organization scope
     * @param studentId student identifier
     */
    @Query(value = "SELECT pg_advisory_xact_lock(hashtextextended(CAST(:organizationId AS text) || ':' || :studentId, 0))",
            nativeQuery = true)
    void acquireOrganizationStudentExecutionLock(@Param("organizationId") UUID organizationId,
                                                  @Param(STUDENT_ID_PARAM) String studentId);

    /**
     * Counts distinct in-flight submissions (attempt_id, source_sha pairs) of the student inside one
     * organization (HU-12.1-T3). Dry runs do not count.
     *
     * @param organizationId organization scope
     * @param studentId student identifier
     * @return number of distinct in-flight submissions
     */
    @Query(value = "SELECT COUNT(DISTINCT (j.attempt_id, j.source_sha)) "
            + IN_FLIGHT_FROM
            + IN_FLIGHT_JOIN
            + "WHERE e.organization_id = :organizationId "
            + "  AND e.student_id = :studentId "
            + IN_FLIGHT_STATES
            + IN_FLIGHT_NOT_DRY_RUN, nativeQuery = true)
    long countDistinctInFlightSubmissionsByOrganizationIdAndStudentId(
            @Param("organizationId") UUID organizationId,
            @Param(STUDENT_ID_PARAM) String studentId);

    /**
     * Checks whether the submission (attempt_id, source_sha pair) is already in flight for the student
     * inside one organization (HU-12.1-T3).
     *
     * @param organizationId organization scope
     * @param studentId student identifier
     * @param attemptId attempt identifier
     * @param sourceSha source git SHA
     * @return true if there is at least one active job for this submission
     */
    @Query(value = "SELECT EXISTS ("
            + "SELECT 1 "
            + IN_FLIGHT_FROM
            + IN_FLIGHT_JOIN
            + "WHERE e.organization_id = :organizationId "
            + "  AND e.student_id = :studentId "
            + "  AND j.attempt_id = :attemptId "
            + "  AND j.source_sha = :sourceSha "
            + IN_FLIGHT_STATES
            + IN_FLIGHT_NOT_DRY_RUN
            + ")", nativeQuery = true)
    boolean isSubmissionInFlightInOrganization(
            @Param("organizationId") UUID organizationId,
            @Param(STUDENT_ID_PARAM) String studentId,
            @Param("attemptId") String attemptId,
            @Param("sourceSha") String sourceSha);
}
