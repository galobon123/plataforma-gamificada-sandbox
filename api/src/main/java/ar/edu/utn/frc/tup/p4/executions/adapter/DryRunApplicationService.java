package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.executions.adapter.controller.DryRunAcceptedResponse;
import ar.edu.utn.frc.tup.p4.executions.adapter.controller.DryRunRequest;
import ar.edu.utn.frc.tup.p4.executions.domain.ChallengeRef;
import ar.edu.utn.frc.tup.p4.executions.domain.DraftConfigCheck;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunDraft;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitDecision;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitPolicy;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunLimitRejectedException;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import ar.edu.utn.frc.tup.p4.executions.domain.RepoRef;
import ar.edu.utn.frc.tup.p4.executions.domain.port.DraftConfigChecker;
import ar.edu.utn.frc.tup.p4.executions.domain.port.DryRunRegistry;
import ar.edu.utn.frc.tup.p4.authz.ActiveOrganizationGuard;
import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.validation.DraftConfigSizeValidator;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Accepts a teacher's dry-run (HU-9.2-T3): checks the draft and queues a job
 * without an execution row.
 */
@Service
public class DryRunApplicationService {

    /**
     * Largest accepted draft in UTF-8 bytes (#407), unified via
     * {@link DraftConfigSizeValidator#MAX_BYTES}.
     */
    static final int MAX_GRADING_CONFIG_BYTES = DraftConfigSizeValidator.MAX_BYTES;

    /** Status the caller sees: the job is waiting for the coordinator. */
    private static final String QUEUED = "QUEUED";

    /** Checks the draft with the rules of the dispatch. */
    private final DraftConfigChecker checker;

    /** Queues the dry-run job. */
    private final DryRunRegistry registry;

    /** Enforces per-challenge limits under the transaction lock. */
    private final DryRunLimitPolicy limitPolicy;

    /** Captures the gateway organization for the queued job. */
    private final OrganizationContext organizationContext;

    /** Refuses work for an organization that is not ACTIVE. */
    private final ActiveOrganizationGuard activeOrganizationGuard;

    /** Creates the dry-run service with request organization context.
     * @param draftConfigChecker checks the draft {@code grading.yml}
     * @param dryRunRegistry queues the dry-run job
     * @param dryRunLimitPolicy enforces limits for the challenge tuple
     * @param orgContext resolves organization and request correlation
     * @param orgGuard refuses work for an organization that is not ACTIVE
     */
    @Autowired
    public DryRunApplicationService(final DraftConfigChecker draftConfigChecker,
                                    final DryRunRegistry dryRunRegistry,
                                    final DryRunLimitPolicy dryRunLimitPolicy,
                                    final OrganizationContext orgContext,
                                    final ActiveOrganizationGuard orgGuard) {
        this.activeOrganizationGuard = orgGuard;
        this.checker = draftConfigChecker;
        this.registry = dryRunRegistry;
        this.limitPolicy = dryRunLimitPolicy;
        this.organizationContext = orgContext;
    }

    /**
     * Validates, limits and queues a draft in one transaction.
     * @param request the draft, the model solution and the private tests
     * @param requestedBy X-User-Id of the teacher, for audit
     * @return the id, the status and the SHA-256 of the draft
     */
    @Transactional
    public DryRunAcceptedResponse accept(final DryRunRequest request, final String requestedBy) {
        if (requestedBy.length() > DryRunDraft.MAX_REQUESTED_BY_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_ERROR,
                    "requested_by exceeds " + DryRunDraft.MAX_REQUESTED_BY_LENGTH + " characters",
                    null, Map.of("field", "requested_by", "max_length", DryRunDraft.MAX_REQUESTED_BY_LENGTH));
        }
        final String config = request.gradingConfig();
        DraftConfigSizeValidator.validate(config);
        final byte[] bytes = config.getBytes(StandardCharsets.UTF_8);
        final DraftConfigCheck check = checker.check(config);
        if (!check.valid()) {
            throw rejection(check);
        }
        final UUID dryRunId = UUID.randomUUID();
        final String sha = Sha256.hex(bytes);
        final GradingInputs inputs = new GradingInputs(
                new RepoRef(request.source().repo(), request.source().sha()),
                new RepoRef(request.tests().repo(), request.tests().sha()),
                request.tests().path());
        final UUID organizationId = organizationContext.currentOrganizationId();
        activeOrganizationGuard.requireActive(organizationId);
        final DryRunLimitDecision limitDecision = limitPolicy.evaluate(ChallengeRef.from(inputs), organizationId);
        if (!limitDecision.allowed()) {
            throw new DryRunLimitRejectedException(limitDecision);
        }
        registry.insertPending(new DryRunDraft(dryRunId, check.profile(), inputs, config, sha, requestedBy,
                organizationId));
        return new DryRunAcceptedResponse(dryRunId.toString(), QUEUED, sha);
    }

    private static ApiException rejection(final DraftConfigCheck check) {
        final ErrorCode code = check.unsupportedProfile()
                ? ErrorCode.SANDBOX_UNSUPPORTED_LANGUAGE
                : ErrorCode.SANDBOX_INVALID_GRADING_CONFIG;
        final Map<String, Object> params = new LinkedHashMap<>();
        if (check.field() != null) {
            params.put("field", check.field());
        }
        if (check.suiteId() != null) {
            params.put("suite_id", check.suiteId());
        }
        return new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, code, check.message(), null, params);
    }
}
