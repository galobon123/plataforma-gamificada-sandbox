package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedResult;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.SuiteState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Decides, before scoring, whether the execution evidence of a composition is complete enough to grade. v1
 * charges an {@code ERROR} or missing suite to the student as zero points; with several components that would turn a
 * runner failure of one component into a wrong solution, so here the grade waits instead. Timeouts and memory
 * limits are resource outcomes of the submitted code and keep their v1 meaning.
 *
 * <p>Readiness is decided per graded component, from the suites the plan assigns to it, so the outcome names the
 * component whose evidence is missing. Support components own no suite and report no evidence, so they are not
 * assessed.
 */
public final class CompositionGradeGate {

    private CompositionGradeGate() {
        // Utility class
    }

    /**
     * @param plan the composition plan of the job
     * @param result the normalized runner result
     * @return gradable, or the outcome of every graded component with the first reason the grade must wait
     */
    public static GradeReadiness assess(final CompositionPlan plan, final NormalizedResult result) {
        return assess(plan, result, Set.of());
    }

    /**
     * Same check, except a component in {@code componentsWithoutSuites} is excused the same way a whole-job
     * compilation failure already excuses every component in the 2-argument overload: its own compilation did
     * not succeed (schema_version 3), so none of its suites running is the expected shape, not a readiness problem.
     *
     * @param plan the composition plan of the job
     * @param result the normalized runner result
     * @param componentsWithoutSuites components excused from needing their own suites, empty for none
     * @return gradable, or the outcome of every graded component with the first reason the grade must wait
     */
    public static GradeReadiness assess(final CompositionPlan plan, final NormalizedResult result,
                                        final Set<String> componentsWithoutSuites) {
        Objects.requireNonNull(plan, "plan must not be null");
        Objects.requireNonNull(result, "result must not be null");
        Objects.requireNonNull(componentsWithoutSuites, "componentsWithoutSuites must not be null");
        final Map<String, NormalizedSuite> reported = result.suites().stream()
                .collect(Collectors.toMap(NormalizedSuite::id, Function.identity(), (first, second) -> first));
        final List<ComponentReadiness> components = new ArrayList<>();
        for (final String componentId : plan.componentIds()) {
            if (plan.isGraded(componentId)) {
                components.add(new ComponentReadiness(componentId,
                        reasonOf(plan, componentId, result, reported, componentsWithoutSuites)));
            }
        }
        return GradeReadiness.of(components);
    }

    private static NotGradableReason reasonOf(final CompositionPlan plan, final String componentId,
                                              final NormalizedResult result,
                                              final Map<String, NormalizedSuite> reported,
                                              final Set<String> componentsWithoutSuites) {
        if (result.compilation() == null) {
            return NotGradableReason.COMPILATION_UNKNOWN;
        }
        if (!result.isCompiled() || componentsWithoutSuites.contains(componentId)) {
            return null;
        }
        for (final String suiteId : plan.suitesOf(componentId)) {
            final NormalizedSuite suite = reported.get(suiteId);
            if (suite == null) {
                return NotGradableReason.SUITE_NOT_EXECUTED;
            }
            if (suite.status() == SuiteState.ERROR) {
                return NotGradableReason.SUITE_ERRORED;
            }
        }
        return null;
    }
}
