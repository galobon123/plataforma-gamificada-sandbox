package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import ar.edu.utn.frc.tup.p4.grading.domain.scoring.ScoreResult;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.SuiteScore;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Groups the suite scores of a {@link ScoreResult} by graded component. Nothing is recalculated: every number is a
 * sum of points the existing calculator assigned from {@code grading.yml}, so no second weight source exists.
 */
public final class CompositionScoring {

    private CompositionScoring() {
        // Utility class
    }

    /**
     * @param plan the composition plan of the job
     * @param result the score the calculator produced for the same suites
     * @return one entry per graded component, in declaration order
     * @throws InvalidCompositionPlanException when the scored suites are not exactly the plan suites
     */
    public static List<ComponentScore> byComponent(final CompositionPlan plan, final ScoreResult result) {
        Objects.requireNonNull(plan, "plan must not be null");
        Objects.requireNonNull(result, "result must not be null");
        final Set<String> scored = new HashSet<>();
        for (final SuiteScore suite : result.suites()) {
            if (!plan.suiteIds().contains(suite.suiteId()) || !scored.add(suite.suiteId())) {
                throw new InvalidCompositionPlanException(PlanViolation.SUITES_DO_NOT_MATCH_CONFIG);
            }
        }
        if (!scored.equals(plan.suiteIds())) {
            throw new InvalidCompositionPlanException(PlanViolation.SUITES_DO_NOT_MATCH_CONFIG);
        }
        final Map<String, SuiteScore> bySuite = result.suites().stream()
                .collect(Collectors.toMap(SuiteScore::suiteId, Function.identity()));
        return plan.componentIds().stream()
                .filter(plan::isGraded)
                .map(id -> sum(id, plan.suitesOf(id), bySuite))
                .toList();
    }

    private static ComponentScore sum(final String componentId, final List<String> suiteIds,
                                      final Map<String, SuiteScore> bySuite) {
        BigDecimal earned = BigDecimal.ZERO;
        BigDecimal max = BigDecimal.ZERO;
        for (final String suiteId : suiteIds) {
            earned = earned.add(bySuite.get(suiteId).earned());
            max = max.add(bySuite.get(suiteId).max());
        }
        return new ComponentScore(componentId, earned.setScale(SuiteScore.SCALE), max.setScale(SuiteScore.SCALE),
                suiteIds);
    }
}
