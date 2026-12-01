package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.executions.adapter.ExecutionRegradeService;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionAccepted;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST adapter of the explicit re-run of an execution that ended in INTERNAL_ERROR (issue #555).
 */
@RestController
@RequestMapping("${app.api.private-path}/admin/executions")
public class ExecutionRegradeController {

    /** Header with the idempotency key. */
    private static final String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";

    /** Cap of the key, the varchar(100) of {@code execution_regrade.idempotency_key} (V38). */
    private static final int IDEMPOTENCY_KEY_MAX_LENGTH = 100;

    /** A person (permissions are evaluated by authz-starter) or a service with the sandbox executions scope. */
    private static final String REQUIRES_USER_OR_SERVICE = "(" + RoleExpressions.REQUIRES_USER_IDENTITY
            + ") or (" + RoleExpressions.REQUIRES_SERVICE_SCOPE + ")";

    /** Transactional boundary of the re-run. */
    private final ExecutionRegradeService regradeService;

    /** Maps a validation rejection to the documented ApiException. */
    private final ExecutionRejectionMapper rejectionMapper;

    /** Shared read that resolves the caller organization and hides other organizations' executions. */
    private final GetExecutionQuery getExecutionQuery;

    /**
     * @param executionRegradeService the transactional boundary of the re-run
     * @param executionRejectionMapper maps rejections to ApiException
     * @param executionQuery shared organization-scoped execution read
     */
    public ExecutionRegradeController(final ExecutionRegradeService executionRegradeService,
                                      final ExecutionRejectionMapper executionRejectionMapper,
                                      final GetExecutionQuery executionQuery) {
        this.regradeService = executionRegradeService;
        this.rejectionMapper = executionRejectionMapper;
        this.getExecutionQuery = executionQuery;
    }

    /**
     * @param id execution to re-run
     * @param idempotencyKey the Idempotency-Key header, may be absent
     * @param principal the caller; its name is the {@code X-User-Id} or {@code X-Service-Id}
     * @return 202 with the execution, QUEUED again, for a new run of the same attempt
     * @throws ar.edu.utn.frc.tup.p4.shared.errors.ApiException when the flow rejects
     */
    @Operation(summary = "Re-run an execution that ended in INTERNAL_ERROR (issue 555)", responses = {
            @ApiResponse(responseCode = "202",
                    description = "Accepted; a new run of the same attempt is queued and consumes no attempt",
                    content = @Content(schema = @Schema(implementation = ExecutionAcceptedResponse.class))),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403",
                    description = "Caller is neither teacher, admin, nor an authorized service (FORBIDDEN)"),
            @ApiResponse(responseCode = "404", description = "Execution not found (SANDBOX_EXECUTION_NOT_FOUND)"),
            @ApiResponse(responseCode = "409",
                    description = "The execution is not in INTERNAL_ERROR (SANDBOX_EXECUTION_NOT_REGRADABLE) or the"
                            + " Idempotency-Key was used for another execution (SANDBOX_IDEMPOTENCY_CONFLICT)"),
            @ApiResponse(responseCode = "422", description = "Missing Idempotency-Key"),
            @ApiResponse(responseCode = "429",
                    description = "Global queue depth reached (SANDBOX_QUEUE_FULL)",
                    headers = @Header(name = "Retry-After", description = "Suggested wait in seconds",
                            schema = @Schema(type = "integer")))
    })
    @PostMapping("/{id}/regrade")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @RequirePermission(value = "sandbox.execution.regrade", legacyRoles = {"teacher", "admin"},
            serviceScopes = "sandbox.executions.use")
    @PreAuthorize(REQUIRES_USER_OR_SERVICE)
    public ExecutionAcceptedResponse regrade(@PathVariable final String id,
            @RequestHeader(value = IDEMPOTENCY_KEY_HEADER, required = false)
            @Size(max = IDEMPOTENCY_KEY_MAX_LENGTH) final String idempotencyKey,
            final Principal principal) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw rejectionMapper.toApiException(ErrorCode.SANDBOX_MISSING_IDEMPOTENCY_KEY);
        }
        getExecutionQuery.byId(id);
        final ExecutionAccepted accepted = regradeService.regrade(id, idempotencyKey, principal.getName());
        return ExecutionAcceptedResponse.from(accepted);
    }
}
