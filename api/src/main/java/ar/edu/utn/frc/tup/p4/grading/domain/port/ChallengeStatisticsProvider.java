package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.stats.ChallengeStatistics;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * Port providing aggregated statistics for a challenge scope.
 */
public interface ChallengeStatisticsProvider {

    /**
     * Resolves grading statistics for the specified challenge tuple.
     *
     * @param testsRepo private tests repository in {@code owner/repo} format
     * @param testsPath relative path to {@code grading.yml}
     * @param passThreshold minimum score percentage (0.0 to 100.0) required to count as approved
     * @param maxFailedTests maximum number of most-failed tests to return
     * @param organizationId organization whose submissions are aggregated
     * @return challenge statistics
     */
    ChallengeStatistics getStatistics(String testsRepo, String testsPath, BigDecimal passThreshold, int maxFailedTests,
                                      UUID organizationId);
}
