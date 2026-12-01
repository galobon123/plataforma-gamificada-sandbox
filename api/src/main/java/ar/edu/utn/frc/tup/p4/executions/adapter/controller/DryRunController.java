package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.adapter.DryRunApplicationService;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.security.Principal;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST adapter of the teacher's dry-run (HU-9.2-T3, HU-9.2-T6, Fix #415).
 */
@RestController
@RequestMapping("${app.api.private-path}/executions")
public class DryRunController {

    /** Only a teacher may try a draft; a service principal is not one. */
    private static final String REQUIRES_USER = RoleExpressions.REQUIRES_USER_IDENTITY;

    /** Teacher or admin may query a dry-run (Fix #415). */
    private static final String REQUIRES_USER_OR_ADMIN = RoleExpressions.REQUIRES_USER_IDENTITY;

    /** Transactional boundary of the dry-run. */
    private final DryRunApplicationService applicationService;

    /** Read side of the dry-run. */
    private final GetDryRunQuery query;

    /**
     * @param dryRunApplicationService the transactional boundary of the dry-run
     * @param getDryRunQuery the read side of the dry-run
     */
    public DryRunController(final DryRunApplicationService dryRunApplicationService,
                            final GetDryRunQuery getDryRunQuery) {
        this.applicationService = dryRunApplicationService;
        this.query = getDryRunQuery;
    }

    /**
     * @param request the draft, the model solution and the private tests
     * @param principal the teacher; its name is the {@code X-User-Id}
     * @return 202 with the id of the queued dry-run
     */
    @Operation(summary = "Request a dry-run of a draft grading.yml", responses = {
            @ApiResponse(responseCode = "202", description = "Accepted; dry-run queued"),
            @ApiResponse(responseCode = "400", description = "Invalid or unreadable request (VALIDATION_ERROR)"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)"),
            @ApiResponse(responseCode = "422", description = "Request rejected by a domain rule"),
            @ApiResponse(responseCode = "429", description = "Rate limit reached")
    })
    @PostMapping("/dry-run")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @RequirePermission(value = "sandbox.dry-run.write", legacyRoles = "teacher")
    @PreAuthorize(REQUIRES_USER)
    public DryRunAcceptedResponse create(@Valid @RequestBody final DryRunRequest request,
                                         final Principal principal) {
        return applicationService.accept(request, principal.getName());
    }

    /**
     * @param dryRunId id of the dry-run, as returned by the POST
     * @param authentication the authenticated caller (author teacher or admin)
     * @return its status and, once graded, the score of each suite
     */
    @Operation(summary = "Query a dry-run", responses = {
            @ApiResponse(responseCode = "200", description = "Dry-run found"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)"),
            @ApiResponse(responseCode = "404", description = "Resource not found")
    })
    @GetMapping("/dry-run/{dry_run_id}")
    @RequirePermission(value = "sandbox.dry-run.read", legacyRoles = {"teacher", "admin"})
    @PreAuthorize(REQUIRES_USER_OR_ADMIN)
    public DryRunResponse get(@PathVariable("dry_run_id") final String dryRunId,
                             final Authentication authentication) {
        return query.byId(dryRunId, authentication);
    }
}
