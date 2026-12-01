package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;

/**
 * REST controller listing the processed executions of a challenge for teachers and admins (issue #575).
 * Separate from the service-only {@code /executions} routes.
 */
@RestController
@RequestMapping("${app.api.private-path}/admin/executions")
@RequirePermission(value = "sandbox.execution.read", legacyRoles = {"teacher", "admin"})
@PreAuthorize(RoleExpressions.REQUIRES_USER_IDENTITY)
public class TeacherExecutionsController {

    /** Read use case. */
    private final ListTeacherExecutionsQuery listQuery;

    /** @param query the teacher list use case */
    public TeacherExecutionsController(final ListTeacherExecutionsQuery query) {
        this.listQuery = Objects.requireNonNull(query, "query");
    }

    /**
     * Lists the real executions (never dry-runs) of one challenge, newest first.
     *
     * @param params the validated query parameters
     * @return a page of executions
     */
    @Operation(summary = "List executions of a challenge (teacher or admin)", responses = {
            @ApiResponse(responseCode = "200", description = "Page of normal executions of the challenge",
                    content = @Content(schema = @Schema(implementation = TeacherExecutionPageResponse.class))),
            @ApiResponse(responseCode = "400", description = "Missing or invalid challenge key, status, dates "
                    + "or pagination (VALIDATION_ERROR)"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller is neither teacher nor admin (FORBIDDEN)")
    })
    @GetMapping
    public TeacherExecutionPageResponse list(@Valid @ParameterObject final TeacherExecutionsParams params) {
        return listQuery.search(params.criteria(), params.pageNumber(), params.pageSize());
    }
}
