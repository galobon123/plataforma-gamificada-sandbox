package ar.edu.utn.frc.tup.p4.grading.domain.composition;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Points of one graded component, added up from the suite scores {@code ScoreCalculator} already produced. It is
 * a view for the report: the grade total stays the one of the {@code ScoreResult}, and no weight exists here.
 *
 * @param componentId the graded component
 * @param earned sum of the earned points of its suites
 * @param max sum of the available points of its suites
 * @param suiteIds its suites, in plan order
 */
public record ComponentScore(String componentId, BigDecimal earned, BigDecimal max, List<String> suiteIds) {

    /**
     * Copies the suite ids so the view cannot change after it is built.
     */
    public ComponentScore {
        Objects.requireNonNull(componentId, "componentId must not be null");
        Objects.requireNonNull(earned, "earned must not be null");
        Objects.requireNonNull(max, "max must not be null");
        suiteIds = List.copyOf(suiteIds);
    }
}
