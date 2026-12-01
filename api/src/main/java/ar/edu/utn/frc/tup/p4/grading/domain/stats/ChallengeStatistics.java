package ar.edu.utn.frc.tup.p4.grading.domain.stats;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * Value object representing aggregated grading metrics for a challenge scope.
 *
 * @param testsRepo private tests repository in {@code owner/repo} format
 * @param testsPath relative path to {@code grading.yml}
 * @param totalSubmissions total count of real submissions of the challenge, graded or not
 * @param completedSubmissions count of real submissions that finished with state {@code COMPLETED}
 * @param gradedSubmissions count of real submissions that finished grading with a score
 * @param approvedSubmissions legacy count of real submissions meeting the technical score threshold
 * @param approvalRate legacy ratio of threshold-qualified to graded submissions, or null if none was graded
 * @param averageScore average score earned across graded submissions, or null if none were graded
 * @param resultsScanned count of stored results read to rank the most-failed tests
 * @param resultsWindow maximum count of results read; when {@code resultsScanned} reaches it the ranking
 *                      covers only the most recent submissions
 * @param mostFailedTests ranked list of tests that failed most frequently within the scanned results
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record ChallengeStatistics(
        String testsRepo,
        String testsPath,
        long totalSubmissions,
        long completedSubmissions,
        long gradedSubmissions,
        long approvedSubmissions,
        BigDecimal approvalRate,
        BigDecimal averageScore,
        long resultsScanned,
        long resultsWindow,
        List<FailedTestStatistic> mostFailedTests
) {

    /**
     * Compact constructor enforcing immutability and non-null bounds.
     */
    public ChallengeStatistics {
        Objects.requireNonNull(testsRepo, "testsRepo must not be null");
        Objects.requireNonNull(testsPath, "testsPath must not be null");
        mostFailedTests = mostFailedTests != null ? List.copyOf(mostFailedTests) : List.of();
        if (totalSubmissions < 0) {
            throw new IllegalArgumentException("totalSubmissions must not be negative");
        }
        if (completedSubmissions < 0) {
            throw new IllegalArgumentException("completedSubmissions must not be negative");
        }
        if (gradedSubmissions < 0) {
            throw new IllegalArgumentException("gradedSubmissions must not be negative");
        }
        if (approvedSubmissions < 0) {
            throw new IllegalArgumentException("approvedSubmissions must not be negative");
        }
        if (resultsScanned < 0 || resultsWindow < 0) {
            throw new IllegalArgumentException("resultsScanned and resultsWindow must not be negative");
        }
    }
}
