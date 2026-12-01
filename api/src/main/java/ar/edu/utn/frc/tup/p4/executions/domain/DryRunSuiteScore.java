package ar.edu.utn.frc.tup.p4.executions.domain;

import java.math.BigDecimal;

/**
 * @param suiteId id of the suite in the draft grading.yml
 * @param earned points earned by the model solution
 * @param max points the suite is worth
 * @param passedTests tests of the suite that passed
 * @param totalTests tests of the suite that were scored
 */
// HU-9.2-T6: the score of one suite, recomputed when the dry-run is read.
public record DryRunSuiteScore(String suiteId, BigDecimal earned, BigDecimal max, int passedTests,
                               int totalTests) {
}
