package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Objects;

/**
 * Evaluated test score result containing total earned and maximum points, plus per-suite breakdown.
 * Note that total earned points is computed from the exact sum of unrounded suite scores and rounded
 * once to 2 decimal places (HALF_UP), so the total may differ by up to 0.01 from the sum of the
 * display-rounded per-suite earned scores.
 *
 * @param earned total points earned across all suites, rounded once to 2 decimal places
 * @param max total maximum points configured across all suites
 * @param suites per-suite score details
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record ScoreResult(
        BigDecimal earned,
        BigDecimal max,
        List<SuiteScore> suites
) {

    /** Default decimal scale for scores. */
    public static final int SCALE = 2;

    /**
     * Compact constructor scaling BigDecimal totals and enforcing non-null constraints.
     */
    public ScoreResult {
        Objects.requireNonNull(earned, "earned must not be null");
        Objects.requireNonNull(max, "max must not be null");
        earned = earned.setScale(SCALE, RoundingMode.HALF_UP);
        max = max.setScale(SCALE, RoundingMode.HALF_UP);
        suites = suites != null ? List.copyOf(suites) : List.of();
    }
}
