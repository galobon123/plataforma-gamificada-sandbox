package ar.edu.utn.frc.tup.p4.grading.adapter.controller.profile;

import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST adapter for querying the grading profile catalog (HU-8.1-T4).
 */
@RestController
@RequestMapping("${app.api.private-path}/grading/profiles")
public class GradingProfileController {

    /** Port for querying the catalog of grading profiles. */
    private final GradingProfileCatalog catalog;

    /**
     * Creates the controller with its catalog port dependency.
     *
     * @param profileCatalog the grading profile catalog port
     */
    public GradingProfileController(final GradingProfileCatalog profileCatalog) {
        this.catalog = profileCatalog;
    }

    /**
     * Lists active grading profiles for teachers and authorized services.
     *
     * @return the list of active grading profiles
     */
    @Operation(summary = "List active grading profiles", responses = {
            @ApiResponse(responseCode = "200", description = "Active profiles"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)")
    })
    @GetMapping
    @RequirePermission(value = "sandbox.grading-profile.read", legacyRoles = "teacher",
            serviceScopes = "sandbox.executions.use")
    @PreAuthorize("(" + RoleExpressions.REQUIRES_USER_IDENTITY + ") or (" + RoleExpressions.REQUIRES_SERVICE_SCOPE + ")")
    public GradingProfilesResponse listActiveProfiles() {
        return GradingProfilesResponse.from(catalog.findActive());
    }
}
