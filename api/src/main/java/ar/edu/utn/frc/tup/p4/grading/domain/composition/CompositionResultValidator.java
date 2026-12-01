package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Strict check of a v2 or v3 result against its {@link CompositionPlan}. It decides only whether the result may be
 * scored; the score itself still comes from {@code ScoreCalculator}.
 */
public final class CompositionResultValidator {

    /** The result schema versions this check accepts. */
    private static final Set<Integer> SUPPORTED_RESULT_VERSIONS = Set.of(2, 3);

    private CompositionResultValidator() {
        // Utility class
    }

    /**
     * Checks that the result declares a supported version and reports exactly the plan suites, each under its
     * component.
     *
     * @param plan the composition plan of the job
     * @param resultSchemaVersion the version the result declares, null when absent
     * @param reported the suites the result reports
     * @return accepted, or the first reason it must not be scored
     */
    public static ResultCheck validate(final CompositionPlan plan, final Integer resultSchemaVersion,
                                       final List<ReportedSuite> reported) {
        return validate(plan, resultSchemaVersion, reported, false);
    }

    /**
     * Checks that the result declares a supported version and reports exactly the plan suites, each under its
     * component. Equivalent to calling the 4-argument overload with every component excused when
     * {@code compilationFailed}, none otherwise (the v2 shape: one compilation for the whole job).
     *
     * @param plan the composition plan of the job
     * @param resultSchemaVersion the version the result declares, null when absent
     * @param reported the suites the result reports
     * @param compilationFailed whether the result reports a failed compilation
     * @return accepted, or the first reason it must not be scored
     */
    public static ResultCheck validate(final CompositionPlan plan, final Integer resultSchemaVersion,
                                       final List<ReportedSuite> reported, final boolean compilationFailed) {
        return validate(plan, resultSchemaVersion, reported,
                compilationFailed ? new HashSet<>(plan.componentIds()) : Set.of());
    }

    /**
     * Same check, except the excuse for a missing suite is per component: one in {@code componentsWithoutSuites}
     * legitimately reports none of its suites (v3: its own compilation did not succeed). A component not in that
     * set must report every suite the plan assigns it.
     *
     * @param plan the composition plan of the job
     * @param resultSchemaVersion the version the result declares, null when absent
     * @param reported the suites the result reports
     * @param componentsWithoutSuites components whose own suites are excused from the plan, empty for none
     * @return accepted, or the first reason it must not be scored
     */
    public static ResultCheck validate(final CompositionPlan plan, final Integer resultSchemaVersion,
                                       final List<ReportedSuite> reported,
                                       final Set<String> componentsWithoutSuites) {
        Objects.requireNonNull(plan, "plan must not be null");
        Objects.requireNonNull(reported, "reported must not be null");
        Objects.requireNonNull(componentsWithoutSuites, "componentsWithoutSuites must not be null");
        if (resultSchemaVersion == null || !SUPPORTED_RESULT_VERSIONS.contains(resultSchemaVersion)) {
            return new ResultCheck(ResultRejection.UNSUPPORTED_RESULT_VERSION);
        }
        final Set<String> seen = new HashSet<>();
        for (final ReportedSuite suite : reported) {
            final ResultRejection problem = checkOne(plan, suite, seen);
            if (problem != null) {
                return new ResultCheck(problem);
            }
        }
        return missingSuiteProblem(plan, seen, componentsWithoutSuites);
    }

    private static ResultCheck missingSuiteProblem(final CompositionPlan plan, final Set<String> seen,
                                                    final Set<String> componentsWithoutSuites) {
        for (final String suiteId : plan.suiteIds()) {
            if (seen.contains(suiteId)) {
                continue;
            }
            final String owner = plan.componentOf(suiteId).orElse(null);
            if (owner == null || !componentsWithoutSuites.contains(owner)) {
                return new ResultCheck(ResultRejection.SUITE_MISSING);
            }
        }
        return new ResultCheck(null);
    }

    private static ResultRejection checkOne(final CompositionPlan plan, final ReportedSuite suite,
                                            final Set<String> seen) {
        final String expected = plan.componentOf(suite.suiteId()).orElse(null);
        if (expected == null) {
            return ResultRejection.SUITE_UNEXPECTED;
        }
        if (!seen.add(suite.suiteId())) {
            return ResultRejection.SUITE_DUPLICATED;
        }
        return expected.equals(suite.componentId()) ? null : ResultRejection.COMPONENT_MISMATCH;
    }
}
