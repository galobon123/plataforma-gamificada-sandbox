package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.CreateExecutionRequest;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.ExecutionRejectionMapper;
import ar.edu.utn.frc.tup.p4.executions.domain.AcceptedJobExtras;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionAccepted;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionIdentity;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicationIdentity;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ComponentStackCatalog;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionRepository;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.executions.domain.port.GradingJobRegistry;
import ar.edu.utn.frc.tup.p4.authz.ActiveOrganizationGuard;
import ar.edu.utn.frc.tup.p4.authz.AuthzIdentity;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Application service for the transactional acceptance of a {@code source} execution.
 */
@Service
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
public class ExecutionApplicationService {

    /** Execution repository port. */
    private final ExecutionRepository executionRepository;

    /** Registry of the grading jobs of source-based runs (HU-1.1-T3). */
    private final GradingJobRegistry gradingJobRegistry;

    /** Admission guard (profile + per-student limit + queue depth) for the source path. */
    private final SourceAdmissionGuard sourceAdmissionGuard;

    /** Maps an idempotency conflict to the documented ApiException. */
    private final ExecutionRejectionMapper rejectionMapper;

    /** Resolves the organization and request correlation captured at admission. */
    private final OrganizationContext organizationContext;

    /** Refuses work for an organization that is not ACTIVE. */
    private final ActiveOrganizationGuard activeOrganizationGuard;

    /** Stack ids of the web stack contract. */
    private final ComponentStackCatalog stackCatalog;

    /** Creates the application service with request organization context.
     * @param repository execution persistence port
     * @param jobRegistry grading job registry
     * @param admissionGuard source admission guard
     * @param mapper idempotency conflict mapper
     * @param orgContext request organization and correlation context
     * @param catalog stack ids a component can be built with
     * @param orgGuard refuses work for an organization that is not ACTIVE
     */
    @Autowired
    public ExecutionApplicationService(final ExecutionRepository repository,
                                       final GradingJobRegistry jobRegistry,
                                       final SourceAdmissionGuard admissionGuard,
                                       final ExecutionRejectionMapper mapper,
                                       final OrganizationContext orgContext,
                                       final ComponentStackCatalog catalog,
                                       final ActiveOrganizationGuard orgGuard) {
        this.stackCatalog = catalog;
        this.activeOrganizationGuard = orgGuard;
        this.executionRepository = repository;
        this.gradingJobRegistry = jobRegistry;
        this.sourceAdmissionGuard = admissionGuard;
        this.rejectionMapper = mapper;
        this.organizationContext = orgContext;
    }

    /**
     * Accepts a source-based execution (HU-1.1-T3, T4): resolves idempotency by key and by
     * (attempt_id, source.sha) pair before the admission limits, then persists the execution and
     * its PENDING grading job only for genuinely new pairs.
     *
     * <p>Order matters for safety and cost: the Idempotency-Key replay is resolved first so a
     * legitimate retry is never blocked by a limit; the (attempt_id, source.sha) replay comes
     * next with the same rationale (issue #214, pt. 3); admission (profile, per-student, queue
     * depth) runs only for new pairs; and every replay validates the caller owns the previous
     * execution before returning it.
     *
     * @param request create execution request with source and tests
     * @param idempotencyKey Idempotency-Key header value
     * @return accepted execution result
     */
    @Transactional
    public ExecutionAccepted acceptSource(final CreateExecutionRequest request, final String idempotencyKey) {
        requireAcceptableStacks(request);
        final String fingerprint = computeSourceFingerprint(request);
        final UUID organizationId = organizationContext.currentOrganizationId();
        final AuthzIdentity identity = organizationContext.currentIdentity();

        // HU-1.1-T4: Idempotency by Idempotency-Key header (before any limit so retries always resolve)
        final Optional<Execution> existingByKey = executionRepository.findByIdempotencyKey(idempotencyKey, organizationId);
        if (existingByKey.isPresent()) {
            return replayByKey(existingByKey.get(), fingerprint);
        }

        // HU-1.1-T4: serialize same-pair requests before the check-then-act below
        gradingJobRegistry.acquireSourcePairLock(request.attemptId(), request.source().sha(), organizationId);

        // HU-1.1-T4: Idempotency by (attempt_id, source.sha) pair, guarded against cross-student
        // leaks. Runs before admission: a re-submission of an already accepted pair must resolve to
        // the existing execution even at the limits (issue #214, pt. 3; 06-api.md §5 promises 202
        // "con cualquier clave"). Only genuinely new pairs reach the admission guard below.
        // HU-12.2-T2: with an evaluation_ref the pair is (attempt_id, source.sha, evaluation_ref); the
        // lock above stays on the submission, which only serializes requests that may share a ref.
        final String ref = request.evaluationRef();
        final Optional<UUID> existingByPair = ref == null
                ? gradingJobRegistry.findExecutionIdByAttemptIdAndSourceSha(
                        request.attemptId(), request.source().sha(), organizationId)
                : gradingJobRegistry.findExecutionIdByAttemptIdAndSourceSha(
                        request.attemptId(), request.source().sha(), ref, organizationId);
        if (existingByPair.isPresent()) {
            return replayByPair(existingByPair.get(), request, fingerprint);
        }

        // Only new work is guarded: a replay of an accepted execution must not depend on the organization state,
        // and nothing is persisted before this point.
        activeOrganizationGuard.requireActive(organizationId);

        // HU-1.1-T3 / HU-12.1-T3: admission for new pairs (profile 422, per-student 429 by submission, queue 429 + Retry-After)
        sourceAdmissionGuard.verify(
                request.profileId(), request.studentId(), request.attemptId(), request.source().sha(), organizationId);

        final ExecutionIdentity executionIdentity = new ExecutionIdentity(idempotencyKey, request.profileId(),
                request.studentId(), request.courseId(), organizationId, identity.traceparent(), identity.requestId());
        final Execution execution = Execution.createForSource(executionIdentity, fingerprint);

        final boolean inserted = executionRepository.saveIfAbsent(execution);
        if (!inserted) {
            final Execution raced = executionRepository.findByIdempotencyKey(idempotencyKey, organizationId)
                    .orElseThrow(() -> new IllegalStateException("Execution was not inserted and could not be found"));
            return replayByKey(raced, fingerprint);
        }

        // HU-1.1-T3: Insert grading job in PENDING state
        final GradingInputs inputs = new GradingInputs(
                new RepoRef(request.source().repo(), request.source().sha()),
                new RepoRef(request.tests().repo(), request.tests().sha()),
                request.tests().path());
        // A request with Practical's publication identity stores it on the job; without one the job is
        // created exactly as before.
        final Optional<PublicationIdentity> publication = request.publication();
        if (!request.componentStackMap().isEmpty()) {
            gradingJobRegistry.insertPendingJob(UUID.fromString(execution.getId()), request.attemptId(),
                    request.profileId(), inputs,
                    new AcceptedJobExtras(ref, publication.orElse(null), request.componentStackMap()),
                    organizationId);
        } else if (publication.isPresent()) {
            gradingJobRegistry.insertPendingJob(UUID.fromString(execution.getId()), request.attemptId(),
                    request.profileId(), inputs, ref, publication.get(), organizationId);
        } else if (ref == null) {
            gradingJobRegistry.insertPendingJob(
                    UUID.fromString(execution.getId()), request.attemptId(), request.profileId(), inputs,
                    organizationId);
        } else {
            gradingJobRegistry.insertPendingJob(
                    UUID.fromString(execution.getId()), request.attemptId(), request.profileId(), inputs, ref,
                    organizationId);
        }

        return new ExecutionAccepted(execution.getId(), execution.getStatus());
    }

    /**
     * Refuses a request whose {@code component_stacks} names a stack outside the contract; nothing is stored.
     *
     * @param request the incoming request
     * @throws ApiException 400 {@code VALIDATION_ERROR} when a stack id is not one of the contract
     */
    private void requireAcceptableStacks(final CreateExecutionRequest request) {
        final Map<String, String> stacks = request.componentStackMap();
        for (final Map.Entry<String, String> entry : stacks.entrySet()) {
            if (!stackCatalog.isKnown(entry.getValue())) {
                throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                        "component_stacks: unknown stack_id '" + entry.getValue() + "' for component '"
                                + entry.getKey() + "'");
            }
        }
    }

    /**
     * Replays an execution already stored under the same Idempotency-Key, returning its real state
     * or rejecting when the payload differs.
     *
     * @param existing the stored execution
     * @param fingerprint fingerprint of the incoming request
     * @return the accepted execution with its current status
     */
    private ExecutionAccepted replayByKey(final Execution existing, final String fingerprint) {
        if (!fingerprint.equals(existing.getBundleFingerprint())) {
            throw rejectionMapper.toApiException(ErrorCode.SANDBOX_IDEMPOTENCY_CONFLICT);
        }
        return new ExecutionAccepted(existing.getId(), existing.getStatus());
    }

    /**
     * Replays an execution stored under the same (attempt_id, source.sha) pair. It only replays when
     * the caller is the same student and the payload fingerprint matches; otherwise it is a conflict
     * (prevents one student reading another's execution through a shared attempt_id).
     *
     * @param executionId the stored execution id
     * @param request the incoming request
     * @param fingerprint fingerprint of the incoming request
     * @return the accepted execution with its real status
     */
    private ExecutionAccepted replayByPair(final UUID executionId, final CreateExecutionRequest request,
                                           final String fingerprint) {
        final Execution existing = executionRepository.findById(executionId.toString())
                .orElseThrow(() -> new IllegalStateException("Execution referenced by grading job not found"));
        final boolean sameStudent = existing.getStudentId().equals(request.studentId());
        if (!sameStudent || !fingerprint.equals(existing.getBundleFingerprint())) {
            throw rejectionMapper.toApiException(ErrorCode.SANDBOX_IDEMPOTENCY_CONFLICT);
        }
        return new ExecutionAccepted(existing.getId(), existing.getStatus());
    }

    /**
     * Computes a SHA-256 fingerprint of the source request using length-prefixed fields to avoid
     * boundary collisions (e.g. ("a:b", "c") vs ("a", "b:c")).
     *
     * @param request the source request
     * @return hex-encoded SHA-256 fingerprint
     */
    private String computeSourceFingerprint(final CreateExecutionRequest request) {
        final StringBuilder raw = new StringBuilder();
        appendField(raw, request.profileId());
        appendField(raw, request.studentId());
        appendField(raw, request.courseId());
        appendField(raw, request.attemptId());
        appendField(raw, request.source().repo());
        appendField(raw, request.source().sha());
        appendField(raw, request.tests().repo());
        appendField(raw, request.tests().sha());
        appendField(raw, request.tests().path());
        if (request.evaluationRef() != null) {
            appendField(raw, request.evaluationRef());
        }
        // Only when present, so the fingerprint of every request without a publication is unchanged.
        if (request.publicationId() != null || request.publicationRevision() != null) {
            appendField(raw, "publication");
            appendField(raw, request.publicationId());
            appendField(raw, request.publicationRevision());
        }
        // Only when present, so the fingerprint of every request without component stacks is unchanged. Sorted by
        // component, since the order of the entries carries no meaning.
        if (!request.componentStackMap().isEmpty()) {
            appendField(raw, "component_stacks");
            new TreeMap<>(request.componentStackMap()).forEach((component, stack) -> {
                appendField(raw, component);
                appendField(raw, stack);
            });
        }
        return Sha256.hex(raw.toString().getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Appends a field as {@code <length>:<value>} so field boundaries are unambiguous.
     *
     * @param out destination buffer
     * @param value field value, null treated as empty
     */
    private static void appendField(final StringBuilder out, final String value) {
        final String safe = value == null ? "" : value;
        out.append(safe.length()).append(':').append(safe);
    }
}
