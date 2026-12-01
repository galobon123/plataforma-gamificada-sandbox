package ar.edu.utn.frc.tup.p4.runner.result;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Everything the runner reports about one run: the compilation, every suite and one record per invocation.
 *
 * <p>The constructor rejects contradictory results, so a consumer never has to defend itself against a runner
 * that reports a suite after a failed compilation, an invocation of a test it never discovered, or a completed
 * suite that left a discovered test without any invocation.
 *
 * @param compilation       outcome of the compilation phase
 * @param compilationReason closed reason when compilation FAILED; null when OK or omitted
 * @param suites            state of each suite, empty when the compilation failed
 * @param invocations       one record per invocation, empty when the compilation failed
 */
@SuppressWarnings("PMD.CommentSize")
public record RunnerResults(
        CompilationStatus compilation, String compilationReason, List<SuiteResult> suites, List<Invocation> invocations) {

    /** Valid closed reasons for a compilation failure. */
    private static final Set<String> VALID_REASONS = Set.of("project_too_large", "timed_out", "rejected");

    /**
     * Backward-compatible constructor without compilationReason.
     *
     * @param compilationStatus outcome of the compilation phase
     * @param suiteResults      state of each suite
     * @param invocationResults records per invocation
     */
    public RunnerResults(CompilationStatus compilationStatus, List<SuiteResult> suiteResults,
                         List<Invocation> invocationResults) {
        this(compilationStatus, null, suiteResults, invocationResults);
    }

    /**
     * Validates the result as a whole and keeps its own immutable copies of the lists.
     */
    public RunnerResults {
        Objects.requireNonNull(compilation, "compilation");
        Objects.requireNonNull(suites, "suites");
        Objects.requireNonNull(invocations, "invocations");
        suites = List.copyOf(suites);
        invocations = List.copyOf(invocations);
        if (compilation == CompilationStatus.OK && compilationReason != null) {
            throw new IllegalArgumentException("compilation OK must not report a reason");
        }
        if (compilationReason != null && !VALID_REASONS.contains(compilationReason)) {
            throw new IllegalArgumentException("unknown compilation reason '" + compilationReason + "'");
        }
        if (compilation == CompilationStatus.FAILED && !(suites.isEmpty() && invocations.isEmpty())) {
            throw new IllegalArgumentException("compilation FAILED: no suite is executed, so none can be reported");
        }
        Map<String, SuiteResult> byId = new HashMap<>();
        for (SuiteResult suite : suites) {
            if (byId.put(suite.id(), suite) != null) {
                throw new IllegalArgumentException("duplicate suite id '" + suite.id() + "'");
            }
        }
        for (Invocation invocation : invocations) {
            SuiteResult suite = byId.get(invocation.suite());
            if (suite == null) {
                throw new IllegalArgumentException("invocation of unknown suite '" + invocation.suite() + "'");
            }
            if (!suite.discovered().contains(invocation.test())) {
                throw new IllegalArgumentException(
                        invocation.test() + " was not discovered by suite '" + suite.id() + "'");
            }
        }
        requireCompletedSuitesToReportEveryTest(suites, invocations);
    }

    private static void requireCompletedSuitesToReportEveryTest(List<SuiteResult> suites,
                                                                List<Invocation> invocations) {
        Map<String, Set<TestId>> reported = invocations.stream().collect(Collectors.groupingBy(
                Invocation::suite, Collectors.mapping(Invocation::test, Collectors.toSet())));
        for (SuiteResult suite : suites) {
            Set<TestId> seen = reported.getOrDefault(suite.id(), Set.of());
            if (suite.status() == SuiteStatus.COMPLETED) {
                for (TestId test : suite.discovered()) {
                    if (!seen.contains(test)) {
                        throw new IllegalArgumentException(
                                "suite '" + suite.id() + "' completed but reported no invocation of " + test);
                    }
                }
            }
        }
    }
}
