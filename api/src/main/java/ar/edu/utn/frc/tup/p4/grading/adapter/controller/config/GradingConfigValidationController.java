package ar.edu.utn.frc.tup.p4.grading.adapter.controller.config;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigRejectedException;
import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.grading.usecase.ValidateGradingConfig;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Validates a draft {@code grading.yml} without writing (HU-8.3-T2).
 */
@RestController
@RequestMapping("${app.api.private-path}/grading/config")
public class GradingConfigValidationController {

    // A teacher or the G05 service (MS plus the sandbox scope) may validate
    // (HU-9.3-T1); role names live in configuration.
    /** Authorization of the endpoint. */
    private static final String REQUIRES_USER_OR_SERVICE = "(" + RoleExpressions.REQUIRES_USER_IDENTITY
            + ") or (" + RoleExpressions.REQUIRES_SERVICE_SCOPE + ")";

    /** The dry validation use case. */
    private final ValidateGradingConfig validateGradingConfig;

    /**
     * @param useCase the dry validation use case
     */
    public GradingConfigValidationController(final ValidateGradingConfig useCase) {
        this.validateGradingConfig = useCase;
    }

    /**
     * @param request the draft to validate
     * @return 200 with the warnings of a valid draft
     */
    @Operation(summary = "Validate a draft grading.yml", responses = {
            @ApiResponse(responseCode = "200", description = "Configuration is valid"),
            @ApiResponse(responseCode = "400", description = "Invalid or unreadable request (VALIDATION_ERROR)"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)"),
            @ApiResponse(responseCode = "422", description = "Request rejected by a domain rule")
    })
    @PostMapping("/validate")
    @RequirePermission(value = "sandbox.grading-config.read", legacyRoles = "teacher",
            serviceScopes = "sandbox.executions.use")
    @PreAuthorize(REQUIRES_USER_OR_SERVICE)
    public ValidateGradingConfigResponse validate(@Valid @RequestBody final ValidateGradingConfigRequest request) {
        try {
            return ValidateGradingConfigResponse.valid(validateGradingConfig.validate(request.gradingConfig()));
        } catch (final GradingConfigRejectedException ex) {
            throw GradingConfigProblemMapper.toApiException(ex);
        }
    }
}
