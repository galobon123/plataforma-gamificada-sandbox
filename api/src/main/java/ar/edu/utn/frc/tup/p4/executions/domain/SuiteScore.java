package ar.edu.utn.frc.tup.p4.executions.domain;

import java.math.BigDecimal;

/**
 * Score and test counts for a single test suite in an execution.
 * @param suiteId unique identifier of the suite in grading.yml
 * @param earned points earned by the submission in this suite
 * @param max maximum possible points configured for this suite
 * @param passedTests count of passed tests in this suite
 * @param totalTests total number of evaluated tests in this suite
 */
public record SuiteScore(String suiteId, BigDecimal earned, BigDecimal max,
                         int passedTests, int totalTests) {
}
