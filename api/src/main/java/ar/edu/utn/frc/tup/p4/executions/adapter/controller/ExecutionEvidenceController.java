package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST adapter that exposes the run evidence of an execution to teachers, admins, and authorized
 * services (issue #569).
 */
@RestController
@RequestMapping("${app.api.private-path}/executions")
public class ExecutionEvidenceController {

    /** A person (permissions are evaluated by authz-starter) or a service with the sandbox executions scope. */
    private static final String REQUIRES_USER_OR_SERVICE = "(" + RoleExpressions.REQUIRES_USER_IDENTITY
            + ") or (" + RoleExpressions.REQUIRES_SERVICE_SCOPE + ")";

    /** Read use case of the stored evidence. */
    private final GetExecutionEvidenceQuery getExecutionEvidenceQuery;

    /**
     * @param evidenceQuery the read use case of the stored evidence
     */
    public ExecutionEvidenceController(final GetExecutionEvidenceQuery evidenceQuery) {
        this.getExecutionEvidenceQuery = evidenceQuery;
    }

    /**
     * @param id execution identifier
     * @return the stdout, stderr and truncated flag the agent delivered
     */
    @Operation(summary = "Read the run evidence of an execution (issue 569)", responses = {
            @ApiResponse(responseCode = "200", description = "Evidence found",
                    content = @Content(schema = @Schema(implementation = ExecutionEvidenceResponse.class))),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403",
                    description = "Caller is neither teacher, admin, nor an authorized service (FORBIDDEN)"),
            @ApiResponse(responseCode = "404",
                    description = "Execution not found or without a stored run evidence"
                            + " (SANDBOX_EXECUTION_NOT_FOUND)")
    })
    @GetMapping("/{id}/evidence")
    @RequirePermission(value = "sandbox.execution.read", legacyRoles = {"teacher", "admin"},
            serviceScopes = "sandbox.executions.use")
    @PreAuthorize(REQUIRES_USER_OR_SERVICE)
    public ExecutionEvidenceResponse evidence(@PathVariable final String id) {
        return getExecutionEvidenceQuery.byId(id);
    }
}
