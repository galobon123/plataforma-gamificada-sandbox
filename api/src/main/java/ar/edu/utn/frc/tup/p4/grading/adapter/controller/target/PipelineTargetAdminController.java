package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.grading.adapter.PipelineTargetAdminService;
import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller for administrative operations on execution targets
 * (HU-10.1-T2). Protected with the configured admin role expression.
 */
@RestController
@RequestMapping("${app.api.private-path}/admin/pipeline-targets")
@PreAuthorize(RoleExpressions.REQUIRES_USER_IDENTITY)
public class PipelineTargetAdminController {

    /** Application service orchestrating target administration. */
    private final PipelineTargetAdminService adminService;

    /** Port checking whether a credential reference is configured. */
    private final CredentialResolver credentialResolver;

    /**
     * Creates the controller with required collaborators.
     *
     * @param service target administration service
     * @param resolver credential resolver port
     */
    public PipelineTargetAdminController(
            final PipelineTargetAdminService service,
            final CredentialResolver resolver) {
        this.adminService = Objects.requireNonNull(service, "service");
        this.credentialResolver = Objects.requireNonNull(resolver, "resolver");
    }

    /**
     * Lists all registered execution targets ordered by id ascending.
     *
     * @return envelope containing all targets
     */
    @Operation(summary = "List pipeline targets", responses = {
            @ApiResponse(responseCode = "200", description = "Targets ordered by id"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)")
    })
    @GetMapping
    @RequirePermission(value = "sandbox.pipeline-target.read", legacyRoles = "admin")
    public PipelineTargetListResponse listAll() {
        final List<PipelineTargetResponse> items = adminService.findAll()
                .stream()
                .map(this::toResponse)
                .toList();
        return new PipelineTargetListResponse(items);
    }

    /**
     * Retrieves a single execution target by identifier.
     *
     * @param id target identifier
     * @return target response
     */
    @Operation(summary = "Get a pipeline target", responses = {
            @ApiResponse(responseCode = "200", description = "Target found"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)"),
            @ApiResponse(responseCode = "404", description = "Resource not found")
    })
    @GetMapping("/{id}")
    @RequirePermission(value = "sandbox.pipeline-target.read", legacyRoles = "admin")
    public PipelineTargetResponse getById(
            @PathVariable("id") final long id) {
        return toResponse(adminService.getById(id));
    }

    /**
     * Registers a new non-default execution target.
     *
     * @param request creation payload
     * @param servletRequest HTTP servlet request
     * @return 201 Created with {@code Location} header and target body
     */
    @Operation(summary = "Register a pipeline target", responses = {
            @ApiResponse(responseCode = "201", description = "Target created"),
            @ApiResponse(responseCode = "400", description = "Invalid or unreadable request (VALIDATION_ERROR)"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)"),
            @ApiResponse(responseCode = "409", description = "Conflict with the current state of the resource"),
            @ApiResponse(responseCode = "422", description = "Request rejected by a domain rule")
    })
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping
    @RequirePermission(value = "sandbox.pipeline-target.write", legacyRoles = "admin")
    public ResponseEntity<PipelineTargetResponse> create(
            @Valid @RequestBody final PipelineTargetCreateRequest request,
            final HttpServletRequest servletRequest) {
        final PipelineTargetKind kind = PipelineTargetAdminService
                .parseSupportedKind(request.kind());
        final PipelineTarget created = adminService.create(
                request.toDomain(kind));
        final URI location = URI.create(
                servletRequest.getRequestURI() + "/" + created.id());
        return ResponseEntity.created(location).body(toResponse(created));
    }

    /**
     * Updates an existing execution target's attributes.
     *
     * @param id target identifier
     * @param request update payload
     * @return updated target response
     */
    @Operation(summary = "Update a pipeline target", responses = {
            @ApiResponse(responseCode = "200", description = "Target updated"),
            @ApiResponse(responseCode = "400", description = "Invalid or unreadable request (VALIDATION_ERROR)"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)"),
            @ApiResponse(responseCode = "404", description = "Resource not found"),
            @ApiResponse(responseCode = "409", description = "Conflict with the current state of the resource"),
            @ApiResponse(responseCode = "422", description = "Request rejected by a domain rule")
    })
    @PutMapping("/{id}")
    @RequirePermission(value = "sandbox.pipeline-target.write", legacyRoles = "admin")
    public PipelineTargetResponse update(
            @PathVariable("id") final long id,
            @Valid @RequestBody final PipelineTargetUpdateRequest request) {
        final PipelineTarget updated = adminService.update(
                id, request.toDomain());
        return toResponse(updated);
    }

    /**
     * Marks an active execution target as the single platform default.
     *
     * @param id target identifier
     * @return updated default target response
     */
    @Operation(summary = "Mark a pipeline target as the default", responses = {
            @ApiResponse(responseCode = "200", description = "Target marked as default"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)"),
            @ApiResponse(responseCode = "404", description = "Resource not found"),
            @ApiResponse(responseCode = "409", description = "Conflict with the current state of the resource"),
            @ApiResponse(responseCode = "422", description = "Request rejected by a domain rule")
    })
    @PostMapping("/{id}/default")
    @RequirePermission(value = "sandbox.pipeline-target.write", legacyRoles = "admin")
    public PipelineTargetResponse markDefault(
            @PathVariable("id") final long id) {
        return toResponse(adminService.markDefault(id));
    }

    /**
     * Deletes a non-default execution target.
     *
     * @param id target identifier
     * @return 204 No Content
     */
    @Operation(summary = "Delete a pipeline target", responses = {
            @ApiResponse(responseCode = "204", description = "Target deleted"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)"),
            @ApiResponse(responseCode = "404", description = "Resource not found"),
            @ApiResponse(responseCode = "409", description = "Conflict with the current state of the resource")
    })
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @DeleteMapping("/{id}")
    @RequirePermission(value = "sandbox.pipeline-target.write", legacyRoles = "admin")
    public ResponseEntity<Void> delete(
            @PathVariable("id") final long id) {
        adminService.delete(id);
        return ResponseEntity.noContent().build();
    }

    private PipelineTargetResponse toResponse(final PipelineTarget target) {
        final boolean configured = credentialResolver.isConfigured(
                target.credentialRef());
        return PipelineTargetResponse.from(target, configured);
    }
}
