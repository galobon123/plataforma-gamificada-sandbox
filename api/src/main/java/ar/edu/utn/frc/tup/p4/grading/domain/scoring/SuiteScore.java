package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Score detail earned for a single test suite.
 *
 * @param suiteId unique identifier of the suite
 * @param earned points earned by the student in this suite
 * @param max maximum possible points configured for this suite
 * @param passedTests count of passed tests in this suite
 * @param totalTests total number of evaluated tests in this suite
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record SuiteScore(
        String suiteId,
        BigDecimal earned,
        BigDecimal max,
        int passedTests,
        int totalTests
) {

    /** Default decimal scale for scores. */
    public static final int SCALE = 2;

    /** Total every challenge is scored over: the suite weights are normalized to add up to this value (#722). */
    public static final BigDecimal TARGET_TOTAL = BigDecimal.valueOf(100);

    /**
     * Compact constructor scaling BigDecimal values and enforcing non-null constraints.
     */
    public SuiteScore {
        Objects.requireNonNull(suiteId, "suiteId must not be null");
        Objects.requireNonNull(earned, "earned must not be null");
        Objects.requireNonNull(max, "max must not be null");
        earned = earned.setScale(SCALE, RoundingMode.HALF_UP);
        max = max.setScale(SCALE, RoundingMode.HALF_UP);
    }

    /**
     * Convenience constructor without test counts.
     *
     * @param newSuiteId unique identifier of the suite
     * @param newEarned points earned
     * @param newMax maximum points
     */
    public SuiteScore(final String newSuiteId, final BigDecimal newEarned, final BigDecimal newMax) {
        this(newSuiteId, newEarned, newMax, 0, 0);
    }
}
