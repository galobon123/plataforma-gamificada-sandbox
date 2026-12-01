package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;

import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Keeps {@code grading.yml} the only owner of suites and points: the plan may correlate suites with components,
 * but it cannot add, drop or rename a suite the configuration defines.
 */
public final class PlanConfigCheck {

    private PlanConfigCheck() {
        // Utility class
    }

    /**
     * @param plan the composition plan of the job
     * @param config the validated grading configuration of the same job
     * @throws InvalidCompositionPlanException when the plan suites are not exactly the configured suites
     */
    public static void require(final CompositionPlan plan, final GradingConfig config) {
        Objects.requireNonNull(plan, "plan must not be null");
        Objects.requireNonNull(config, "config must not be null");
        final Set<String> configured = new HashSet<>();
        for (final GradingSuite suite : config.getSuites()) {
            configured.add(suite.getId());
        }
        if (!configured.equals(plan.suiteIds())) {
            throw new InvalidCompositionPlanException(PlanViolation.SUITES_DO_NOT_MATCH_CONFIG);
        }
    }
}
