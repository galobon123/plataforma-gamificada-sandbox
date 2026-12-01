package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import java.util.List;

/**
 * Normalized test execution result produced by the runner and grader-agent.
 *
 * @param compilation compilation outcome
 * @param suites normalized suite outcomes in execution order
 * @param tests normalized individual test outcomes
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record NormalizedResult(
        Compilation compilation,
        List<NormalizedSuite> suites,
        List<NormalizedTest> tests
) {

    /**
     * Compact constructor ensuring immutability; compilation may be null for job-level timeouts or OOM.
     */
    public NormalizedResult {
        suites = suites != null ? List.copyOf(suites) : List.of();
        tests = tests != null ? List.copyOf(tests) : List.of();
    }

    /**
     * Checks if compilation succeeded.
     *
     * @return true if compilation is OK
     */
    public boolean isCompiled() {
        return compilation != null && compilation.isOk();
    }
}
