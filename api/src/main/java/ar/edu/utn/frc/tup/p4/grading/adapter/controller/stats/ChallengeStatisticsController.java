package ar.edu.utn.frc.tup.p4.grading.adapter.controller.stats;

import ar.edu.utn.frc.tup.p4.authz.OrganizationContext;
import ar.edu.utn.frc.tup.p4.authz.RequirePermission;
import ar.edu.utn.frc.tup.p4.grading.domain.stats.ChallengeStatistics;
import ar.edu.utn.frc.tup.p4.grading.usecase.GetChallengeStatistics;
import ar.edu.utn.frc.tup.p4.security.RoleExpressions;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.Objects;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing grading statistics per challenge for teachers.
 */
@RestController
@RequestMapping("${app.api.private-path}/grading/challenges/statistics")
@RequirePermission(value = "sandbox.statistics.read", legacyRoles = "teacher")
@PreAuthorize(RoleExpressions.REQUIRES_USER_IDENTITY)
public class ChallengeStatisticsController {

    /** Default pass threshold as a string literal for Spring request mapping. */
    public static final String DEFAULT_PASS_THRESHOLD_STR = "60.0";

    /** Default max failed tests limit as a string literal for Spring request mapping. */
    public static final String DEFAULT_MAX_FAILED_TESTS_STR = "10";

    /** Maximum allowed limit of failed tests in ranking. */
    public static final long MAX_FAILED_TESTS_LIMIT = 100L;

    /** Domain use case resolving statistics. */
    private final GetChallengeStatistics getChallengeStatistics;

    /** Resolves the caller's organization before aggregating. */
    private final OrganizationContext organizationContext;

    /**
     * Creates controller with required use case.
     *
     * @param useCase challenge statistics use case
     * @param orgContext organization context resolver
     */
    public ChallengeStatisticsController(final GetChallengeStatistics useCase, final OrganizationContext orgContext) {
        this.getChallengeStatistics = Objects.requireNonNull(useCase, "useCase");
        this.organizationContext = Objects.requireNonNull(orgContext, "orgContext");
    }

    /**
     * Returns challenge grading statistics.
     *
     * @param testsRepo private tests repository in {@code owner/repo} format
     * @param testsPath relative path to {@code grading.yml}
     * @param passThreshold deprecated technical score threshold retained for compatibility (default 60.0%)
     * @param maxFailedTests maximum number of most-failed tests to return (default 10)
     * @return challenge grading statistics wire response
     */
    @Operation(summary = "Grading statistics per challenge", responses = {
            @ApiResponse(responseCode = "200", description = "Statistics of the challenge"),
            @ApiResponse(responseCode = "400", description = "Invalid or unreadable request (VALIDATION_ERROR)"),
            @ApiResponse(responseCode = "401", description = "Missing identity headers (UNAUTHENTICATED)"),
            @ApiResponse(responseCode = "403", description = "Caller role not allowed (FORBIDDEN)")
    })
    @GetMapping
    public ChallengeStatisticsResponse get(
            @RequestParam("tests_repo")
            @NotBlank
            @Size(max = TestsScope.REPO_MAX_LENGTH)
            @Pattern(regexp = TestsScope.REPO_PATTERN)
            final String testsRepo,
            @RequestParam("tests_path")
            @NotBlank
            @Size(max = TestsScope.TESTS_PATH_MAX_LENGTH)
            @Pattern(regexp = TestsScope.TESTS_PATH_PATTERN)
            final String testsPath,
            @Parameter(
                    deprecated = true,
                    description = "Obsoleto: el Sandbox no decide la aprobación, la decide el Motor; "
                            + "se mantiene por compatibilidad y se retirará cuando se confirme que ningún servicio lo usa.")
            @RequestParam(name = "pass_threshold", required = false, defaultValue = DEFAULT_PASS_THRESHOLD_STR)
            @DecimalMin("0.0")
            @DecimalMax("100.0")
            final BigDecimal passThreshold,
            @RequestParam(name = "max_failed_tests", required = false, defaultValue = DEFAULT_MAX_FAILED_TESTS_STR)
            @Min(1)
            @Max(MAX_FAILED_TESTS_LIMIT)
            final Integer maxFailedTests) {
        final ChallengeStatistics domain = getChallengeStatistics.execute(
                testsRepo, testsPath, passThreshold, maxFailedTests, organizationContext.currentOrganizationId());
        return ChallengeStatisticsResponse.from(domain);
    }
}
