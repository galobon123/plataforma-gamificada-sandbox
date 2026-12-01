package ar.edu.utn.frc.tup.p4.grading.domain.scoring;

import java.util.List;
import java.util.Objects;

/**
 * Outcome of evaluating one configured suite against the normalized result.
 *
 * <p>Every test selected by the suite is present with its effective status. A selected test that
 * does not appear in the normalized result is marked {@link TestStatus#NOT_RUN} (HU-4.2-T3).
 *
 * @param suiteId unique identifier of the suite
 * @param tests selected tests of the suite with their effective status, in resolution order
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record EvaluatedSuite(String suiteId, List<EvaluatedTest> tests) {

    /**
     * Compact constructor ensuring immutability and non-null values.
     */
    public EvaluatedSuite {
        Objects.requireNonNull(suiteId, "suiteId must not be null");
        tests = tests != null ? List.copyOf(tests) : List.of();
    }

    /**
     * Counts the tests whose effective status is {@link TestStatus#PASSED}.
     *
     * @return number of approved tests
     */
    public int passedTests() {
        int passed = 0;
        for (final EvaluatedTest test : tests) {
            if (test.status().isPassed()) {
                passed++;
            }
        }
        return passed;
    }
}
