package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.adapter.GradingProfileAdminService;
import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ProfileInvariantException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.util.Objects;

/**
 * REST controller for administrative operations on the
 * grading profile catalog (HU-8.2-T1).
 */
@RestController
@RequestMapping("${app.api.private-path}/admin/grading/profiles")
@PreAuthorize(RoleExpressions.REQUIRES_USER_IDENTITY)
public class GradingProfileAdminController {

    /** Permission for administrative profile catalog operations. */
    private static final String PROFILE_PERMISSION = "sandbox.grading-profile.write";

    /** Legacy role required for administrative profile catalog operations. */
    private static final String LEGACY_ADMIN_ROLE = "admin";

    /** Response code 200 for OpenAPI. */
    private static final String OK = "200";
    /** Response code 401 for OpenAPI. */
    private static final String UNAUTHORIZED = "401";
    /** Response code 403 for OpenAPI. */
    private static final String FORBIDDEN = "403";
    /** Response code 404 for OpenAPI. */
    private static final String NOT_FOUND = "404";
    /** Description of the 401 response. */
    private static final String UNAUTHORIZED_DESC = "Missing identity headers (UNAUTHENTICATED)";
    /** Description of the 403 response. */
    private static final String FORBIDDEN_DESC = "Caller role not allowed (FORBIDDEN)";
    /** Description of the 404 response. */
    private static final String NOT_FOUND_DESC = "Resource not found";

    /** Service orchestrating administrative profile operations. */
    private final GradingProfileAdminService adminService;

    /** Factory for RFC 9457 problem detail responses. */
    private final ProblemFactory problems;

    /**
     * Creates the admin controller with required collaborators.
     *
     * @param service admin application service
     * @param problemFactory factory for RFC 9457 problem responses
     */
    public GradingProfileAdminController(final GradingProfileAdminService service,
                                         final ProblemFactory problemFactory) {
        this.adminService = Objects.requireNonNull(service, "service");
        this.problems = Objects.requireNonNull(problemFactory, "problemFactory");
    }

    /**
     * Lists all catalog profiles ordered by id.
     *
     * @return all profiles in the catalog
     */
    @Operation(summary = "List all grading profiles", responses = {
            @ApiResponse(responseCode = OK, description = "All profiles, active or not"),
            @ApiResponse(responseCode = UNAUTHORIZED, description = UNAUTHORIZED_DESC),
            @ApiResponse(responseCode = FORBIDDEN, description = FORBIDDEN_DESC)
    })
    @GetMapping
    @RequirePermission(value = PROFILE_PERMISSION, legacyRoles = LEGACY_ADMIN_ROLE)
    public GradingProfilesAdminResponse listAllProfiles() {
        return GradingProfilesAdminResponse.from(adminService.findAll());
    }

    /**
     * Retrieves a single profile by identifier.
     *
     * @param id profile identifier
     * @return profile admin representation
     */
    @Operation(summary = "Get a grading profile", responses = {
            @ApiResponse(responseCode = OK, description = "Profile found"),
            @ApiResponse(responseCode = UNAUTHORIZED, description = UNAUTHORIZED_DESC),
            @ApiResponse(responseCode = FORBIDDEN, description = FORBIDDEN_DESC),
            @ApiResponse(responseCode = NOT_FOUND, description = NOT_FOUND_DESC)
    })
    @GetMapping("/{id}")
    @RequirePermission(value = PROFILE_PERMISSION, legacyRoles = LEGACY_ADMIN_ROLE)
    public GradingProfileAdminResponse getProfile(@PathVariable("id") final String id) {
        return GradingProfileAdminResponse.from(adminService.getById(id));
    }

    /**
     * Registers a new grading profile in the catalog.
     *
     * @param request creation request
     * @param servletRequest HTTP servlet request
     * @return 201 created response with Location header
     */
    @Operation(summary = "Create a grading profile", responses = {
            @ApiResponse(responseCode = "201", description = "Profile created"),
            @ApiResponse(responseCode = "400", description = "Invalid or unreadable request (VALIDATION_ERROR)"),
            @ApiResponse(responseCode = UNAUTHORIZED, description = UNAUTHORIZED_DESC),
            @ApiResponse(responseCode = FORBIDDEN, description = FORBIDDEN_DESC),
            @ApiResponse(responseCode = "409", description = "Conflict with the current state of the resource"),
            @ApiResponse(responseCode = "422", description = "Request rejected by a domain rule")
    })
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping
    @RequirePermission(value = PROFILE_PERMISSION, legacyRoles = LEGACY_ADMIN_ROLE)
    public ResponseEntity<GradingProfileAdminResponse> createProfile(
            @Valid @RequestBody final CreateGradingProfileRequest request,
            final HttpServletRequest servletRequest) {
        final GradingProfile domain = request.toDomain();
        final GradingProfile created = adminService.create(domain);
        final URI location = URI.create(servletRequest.getRequestURI() + "/" + created.id());
        return ResponseEntity.created(location).body(GradingProfileAdminResponse.from(created));
    }

    /**
     * Updates an existing profile's attributes.
     *
     * @param id profile identifier
     * @param request update request
     * @return updated profile admin representation
     */
    @Operation(summary = "Update a grading profile", responses = {
            @ApiResponse(responseCode = OK, description = "Profile updated"),
            @ApiResponse(responseCode = "400", description = "Invalid or unreadable request (VALIDATION_ERROR)"),
            @ApiResponse(responseCode = UNAUTHORIZED, description = UNAUTHORIZED_DESC),
            @ApiResponse(responseCode = FORBIDDEN, description = FORBIDDEN_DESC),
            @ApiResponse(responseCode = NOT_FOUND, description = NOT_FOUND_DESC),
            @ApiResponse(responseCode = "409", description = "Conflict with the current state of the resource"),
            @ApiResponse(responseCode = "422", description = "Request rejected by a domain rule")
    })
    @PutMapping("/{id}")
    @RequirePermission(value = PROFILE_PERMISSION, legacyRoles = LEGACY_ADMIN_ROLE)
    public GradingProfileAdminResponse updateProfile(
            @PathVariable("id") final String id,
            @Valid @RequestBody final UpdateGradingProfileRequest request) {
        final GradingProfile updated = adminService.updateFromStored(id, stored -> request.toDomain(id, stored));
        return GradingProfileAdminResponse.from(updated);
    }

    /**
     * Activates a profile in the catalog.
     *
     * @param id profile identifier
     * @return activated profile admin representation
     */
    @Operation(summary = "Activate a grading profile", responses = {
            @ApiResponse(responseCode = OK, description = "Profile activated"),
            @ApiResponse(responseCode = UNAUTHORIZED, description = UNAUTHORIZED_DESC),
            @ApiResponse(responseCode = FORBIDDEN, description = FORBIDDEN_DESC),
            @ApiResponse(responseCode = NOT_FOUND, description = NOT_FOUND_DESC)
    })
    @PostMapping("/{id}/activate")
    @RequirePermission(value = PROFILE_PERMISSION, legacyRoles = LEGACY_ADMIN_ROLE)
    public GradingProfileAdminResponse activateProfile(@PathVariable("id") final String id) {
        return GradingProfileAdminResponse.from(adminService.activate(id));
    }

    /**
     * Deactivates a profile in the catalog.
     *
     * @param id profile identifier
     * @return deactivated profile admin representation
     */
    @Operation(summary = "Deactivate a grading profile", responses = {
            @ApiResponse(responseCode = OK, description = "Profile deactivated"),
            @ApiResponse(responseCode = UNAUTHORIZED, description = UNAUTHORIZED_DESC),
            @ApiResponse(responseCode = FORBIDDEN, description = FORBIDDEN_DESC),
            @ApiResponse(responseCode = NOT_FOUND, description = NOT_FOUND_DESC),
            @ApiResponse(responseCode = "409", description = "Conflict with the current state of the resource")
    })
    @PostMapping("/{id}/deactivate")
    @RequirePermission(value = PROFILE_PERMISSION, legacyRoles = LEGACY_ADMIN_ROLE)
    public GradingProfileAdminResponse deactivateProfile(@PathVariable("id") final String id) {
        return GradingProfileAdminResponse.from(adminService.deactivate(id));
    }

    /**
     * Translates domain invariant validation failures to 422 SANDBOX_PROFILE_INVALID.
     *
     * @param ex domain validation exception
     * @param request HTTP request
     * @return 422 problem response naming the invalid field in params
     */
    @ExceptionHandler(ProfileInvariantException.class)
    public ResponseEntity<ProblemDetail> handleDomainValidation(
            final ProfileInvariantException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.SANDBOX_PROFILE_INVALID,
                ex.getMessage(), request)
                .param("field", ex.getField())
                .response();
    }
}
