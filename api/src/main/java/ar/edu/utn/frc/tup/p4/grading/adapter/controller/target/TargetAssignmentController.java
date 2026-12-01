package ar.edu.utn.frc.tup.p4.grading.adapter.controller.target;

import ar.edu.utn.frc.tup.p4.grading.adapter.TargetAssignmentService;
import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.grading.domain.AssignmentLockedException;
import ar.edu.utn.frc.tup.p4.grading.domain.NoDefaultPipelineTargetException;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetNotAssignableException;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ar.edu.utn.frc.tup.p4.shared.errors.ProblemFactory;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.security.Principal;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing pipeline target assignment (HU-10.3-T2, HU-10.3-T3).
 */
@RestController
@RequestMapping("${app.api.private-path}/grading/targets/assignment")
@PreAuthorize(RoleExpressions.REQUIRES_USER_IDENTITY)
public class TargetAssignmentController {

    /** Service resolving the challenge target assignment state. */
    private final TargetAssignmentService service;

    /** Factory for RFC 9457 problem detail responses. */
    private final ProblemFactory problems;

    /**
     * Creates controller with required collaborators.
     *
     * @param assignmentService target assignment service
     * @param problemFactory factory for problem details
     */
    public TargetAssignmentController(final TargetAssignmentService assignmentService,
                                      final ProblemFactory problemFactory) {
        this.service = Objects.requireNonNull(assignmentService, "assignmentService");
        this.problems = Objects.requireNonNull(problemFactory, "problemFactory");
    }

    /**
     * Returns target assignment state for given challenge tuple.
     *
     * @param testsRepo repository of tests
     * @param testsPath relative path to tests
     * @return target assignment response
     */
    @Operation(summary = "Get the pipeline target assigned to a challenge", responses = {
            @ApiResponse(responseCode = "200", description = "Assigned and available targets"),
            @ApiResponse(responseCode = "400", description = "Invalid or unreadable request (VALIDATION_ERROR)"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)"),
            @ApiResponse(responseCode = "503", description = "No active default pipeline target is available (SANDBOX_PIPELINE_TARGET_UNAVAILABLE)")
    })
    @GetMapping
    @RequirePermission(value = "sandbox.target-assignment.read", legacyRoles = {"teacher", "admin"})
    public TargetAssignmentResponse get(
            @RequestParam("tests_repo")
            @NotBlank
            @Size(max = TestsScope.REPO_MAX_LENGTH)
            @Pattern(regexp = TestsScope.REPO_PATTERN)
            final String testsRepo,
            @RequestParam("tests_path")
            @NotBlank
            @Size(max = TestsScope.TESTS_PATH_MAX_LENGTH)
            @Pattern(regexp = TestsScope.TESTS_PATH_PATTERN)
            final String testsPath) {
        return service.get(testsRepo, testsPath);
    }

    /**
     * Assigns, changes or clears target assignment.
     *
     * @param request target assignment request
     * @param principal authenticated user principal
     * @return updated target assignment response
     */
    @Operation(summary = "Assign, change or clear the pipeline target of a challenge", responses = {
            @ApiResponse(responseCode = "200", description = "Assignment stored"),
            @ApiResponse(responseCode = "400", description = "Invalid or unreadable request (VALIDATION_ERROR)"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)"),
            @ApiResponse(responseCode = "409", description = "Conflict with the current state of the resource"),
            @ApiResponse(responseCode = "422", description = "Request rejected by a domain rule"),
            @ApiResponse(responseCode = "503", description = "No active default pipeline target is available (SANDBOX_PIPELINE_TARGET_UNAVAILABLE)")
    })
    @PutMapping
    @RequirePermission(value = "sandbox.target-assignment.write", legacyRoles = {"teacher", "admin"})
    public TargetAssignmentResponse put(
            @Valid @RequestBody final TargetAssignmentRequest request,
            final Principal principal) {
        final String actor = principal != null && principal.getName() != null
                ? principal.getName()
                : "system";
        return service.assign(request.testsRepo(), request.testsPath(), request.targetId(), actor);
    }

    /**
     * Maps assignment locked domain exceptions to 409 conflict.
     *
     * @param ex locked exception
     * @param request failed HTTP request
     * @return 409 problem detail response
     */
    @ExceptionHandler(AssignmentLockedException.class)
    public ResponseEntity<ProblemDetail> handleLocked(
            final AssignmentLockedException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.CONFLICT, ErrorCode.SANDBOX_TARGET_ASSIGNMENT_LOCKED,
                ex.getMessage(), request).response();
    }

    /**
     * Maps target not assignable domain exceptions to 422.
     *
     * @param ex not assignable exception
     * @param request failed HTTP request
     * @return 422 problem detail response
     */
    @ExceptionHandler(TargetNotAssignableException.class)
    public ResponseEntity<ProblemDetail> handleNotAssignable(
            final TargetNotAssignableException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCode.SANDBOX_TARGET_NOT_ASSIGNABLE,
                ex.getMessage(), request).response();
    }

    /**
     * Maps missing default pipeline target domain exceptions to 503.
     *
     * @param ex no default target exception
     * @param request failed HTTP request
     * @return 503 problem detail response
     */
    @ExceptionHandler(NoDefaultPipelineTargetException.class)
    public ResponseEntity<ProblemDetail> handleNoDefaultTarget(
            final NoDefaultPipelineTargetException ex, final HttpServletRequest request) {
        return problems.of(HttpStatus.SERVICE_UNAVAILABLE,
                ErrorCode.SANDBOX_PIPELINE_TARGET_UNAVAILABLE,
                ex.getMessage(), request).response();
    }
}
