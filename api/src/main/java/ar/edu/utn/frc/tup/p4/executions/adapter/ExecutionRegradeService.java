package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.authz.ActiveOrganizationGuard;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.ExecutionRejectionMapper;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionAccepted;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.RegradeOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionRegrader;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.port.QueueDepthPolicy;
import ar.edu.utn.frc.tup.p4.executions.domain.port.RegradeRegistry;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Explicit re-run of an execution that ended in INTERNAL_ERROR (issue #555). It is a new run of the
 * same attempt and sha, so it does not consume a student attempt: no new execution, no new job.
 *
 * <p>The per-student in-flight limit is not checked on purpose. The submission was already admitted
 * and a 429 caused by the student's own running executions would leave the teacher with no way out;
 * the re-run is bounded anyway, because an execution can only be re-run from INTERNAL_ERROR. The global
 * queue depth is checked: it is transient (it answers Retry-After) and protects the CI destinations.</p>
 */
@Service
public class ExecutionRegradeService {

    /** Re-runs the execution and moves it back to QUEUED. */
    private final ExecutionRegrader regrader;

    /** Idempotency keys of the re-runs. */
    private final RegradeRegistry registry;

    /** Reads the current state of a replayed execution. */
    private final ExecutionRepository executions;

    /** Global queue depth, the only admission limit that applies to a re-run. */
    private final QueueDepthPolicy queueDepth;

    /** Maps the rejections to the documented ApiException. */
    private final ExecutionRejectionMapper rejectionMapper;

    /** Organization of the caller. */
    private final OrganizationContext organizationContext;

    /** A job is only claimed for an ACTIVE organization, so a re-run for another one would stay PENDING. */
    private final ActiveOrganizationGuard activeOrganizationGuard;

    /**
     * @param executionRegrader re-runs the execution
     * @param regradeRegistry idempotency keys of the re-runs
     * @param executionRepository reads the state of a replayed execution
     * @param queueDepthPolicy global queue depth guard
     * @param mapper rejection mapper
     * @param context organization of the caller
     * @param organizationGuard refuses a re-run for an organization that is not ACTIVE
     */
    public ExecutionRegradeService(final ExecutionRegrader executionRegrader,
                                   final RegradeRegistry regradeRegistry,
                                   final ExecutionRepository executionRepository,
                                   final QueueDepthPolicy queueDepthPolicy,
                                   final ExecutionRejectionMapper mapper,
                                   final OrganizationContext context,
                                   final ActiveOrganizationGuard organizationGuard) {
        this.regrader = executionRegrader;
        this.registry = regradeRegistry;
        this.executions = executionRepository;
        this.queueDepth = queueDepthPolicy;
        this.rejectionMapper = mapper;
        this.organizationContext = context;
        this.activeOrganizationGuard = organizationGuard;
    }

    /**
     * Re-runs the execution once per {@code Idempotency-Key}. A replay resolves before the queue
     * limit, so a legitimate retry is never blocked by it.
     *
     * @param executionId execution to re-run, as it came in the path
     * @param idempotencyKey Idempotency-Key header value
     * @param requestedBy teacher or admin who asked
     * @return the accepted execution: QUEUED for a new re-run, its current state for a replay
     * @throws ApiException 404 unknown execution, 409 not in INTERNAL_ERROR or key used for another
     *     execution, 429 queue full; 404 also when the organization is not ACTIVE
     */
    @Transactional
    public ExecutionAccepted regrade(final String executionId, final String idempotencyKey,
                                     final String requestedBy) {
        final UUID id = parse(executionId);
        registry.lock(idempotencyKey);
        final Optional<UUID> previous = registry.executionOf(idempotencyKey);
        if (previous.isPresent()) {
            return replay(previous.get(), id);
        }
        activeOrganizationGuard.requireActive(organizationContext.currentOrganizationId());
        if (!queueDepth.isUnderLimit()) {
            throw rejectionMapper.toApiException(ErrorCode.SANDBOX_QUEUE_FULL, queueDepth.getRetryAfterSeconds());
        }
        final RegradeOutcome outcome = regrader.regrade(id);
        if (outcome == RegradeOutcome.NOT_FOUND) {
            throw notFound(executionId);
        }
        if (outcome == RegradeOutcome.NOT_REGRADABLE_NON_RETRYABLE) {
            throw rejectionMapper.toApiExceptionWithDetail(ErrorCode.SANDBOX_EXECUTION_NOT_REGRADABLE,
                    "The grading configuration is invalid and cannot be regraded; fix the configuration and resubmit.",
                    Map.of("executionId", executionId));
        }
        if (outcome == RegradeOutcome.NOT_REGRADABLE) {
            throw rejectionMapper.toApiException(ErrorCode.SANDBOX_EXECUTION_NOT_REGRADABLE,
                    Map.of("executionId", executionId));
        }
        registry.record(idempotencyKey, id, requestedBy);
        return new ExecutionAccepted(id.toString(), ExecutionStatus.QUEUED);
    }

    private ExecutionAccepted replay(final UUID recorded, final UUID requested) {
        if (!recorded.equals(requested)) {
            throw rejectionMapper.toApiException(ErrorCode.SANDBOX_IDEMPOTENCY_CONFLICT);
        }
        final ExecutionStatus current = executions.findById(recorded.toString())
                .orElseThrow(() -> new IllegalStateException("Re-run execution not found: " + recorded))
                .getStatus();
        return new ExecutionAccepted(recorded.toString(), current);
    }

    private UUID parse(final String executionId) {
        try {
            return UUID.fromString(executionId);
        } catch (IllegalArgumentException ex) {
            final ApiException malformed = notFound(executionId);
            malformed.initCause(ex);
            throw malformed;
        }
    }

    private ApiException notFound(final String executionId) {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCode.SANDBOX_EXECUTION_NOT_FOUND,
                "No execution exists with that identifier.", null, Map.of("executionId", executionId));
    }
}
