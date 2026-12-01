package ar.edu.utn.frc.tup.p4.grading.adapter.controller.tool;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.grading.domain.tool.ToolCatalog;
import ar.edu.utn.frc.tup.p4.grading.usecase.tool.ToolValidationResult;
import ar.edu.utn.frc.tup.p4.grading.usecase.tool.ValidateToolUseCase;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST adapter for the predefined tools catalog and read-only validation (HU-12.3-T4, D56).
 */
@RestController
@RequestMapping("${app.api.private-path}/grading/tools")
public class GradingToolsController {

    /** Authorization of the endpoints: a permitted person or an authorized service. */
    private static final String REQUIRES_USER_OR_SERVICE = "(" + RoleExpressions.REQUIRES_USER_IDENTITY
            + ") or (" + RoleExpressions.REQUIRES_SERVICE_SCOPE + ")";

    /** Port for querying the predefined tools catalog. */
    private final ToolCatalog catalog;

    /** Use case for dry tool validation. */
    private final ValidateToolUseCase validateToolUseCase;

    /**
     * Creates the controller with its dependencies.
     *
     * @param toolCatalog         the predefined tools catalog
     * @param validateUseCase     the tool validation use case
     */
    public GradingToolsController(final ToolCatalog toolCatalog,
                                   final ValidateToolUseCase validateUseCase) {
        this.catalog = toolCatalog;
        this.validateToolUseCase = validateUseCase;
    }

    /**
     * Lists all predefined tools with their descriptions and parameters.
     *
     * @return the catalog of predefined tools
     */
    @Operation(summary = "List predefined tools catalog", responses = {
            @ApiResponse(responseCode = "200", description = "Predefined tools catalog"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)")
    })
    @GetMapping
    @RequirePermission(value = "sandbox.grading-config.read", legacyRoles = "teacher",
            serviceScopes = "sandbox.executions.use")
    @PreAuthorize(REQUIRES_USER_OR_SERVICE)
    public ToolsResponse listTools() {
        return ToolsResponse.from(catalog.findAll());
    }

    /**
     * Validates a tool configuration without executing anything or consuming quota (D56).
     * Always returns HTTP 200; whether the configuration is valid is in {@code valid}.
     *
     * @param request the tool, language, version and parameters to validate
     * @return validation result with {@code valid} flag and any error messages
     */
    @Operation(summary = "Validate a tool configuration (read-only, no execution)", responses = {
            @ApiResponse(responseCode = "200", description = "Validation result (valid or not)"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)")
    })
    @PostMapping("/validate")
    @RequirePermission(value = "sandbox.grading-config.read", legacyRoles = "teacher",
            serviceScopes = "sandbox.executions.use")
    @PreAuthorize(REQUIRES_USER_OR_SERVICE)
    public ValidateToolResponse validate(@RequestBody final ValidateToolRequest request) {
        final ToolValidationResult result = validateToolUseCase.validate(
                request.tool(),
                request.language(),
                request.version(),
                request.parameters());
        return ValidateToolResponse.of(result.valid(), result.errors());
    }
}
