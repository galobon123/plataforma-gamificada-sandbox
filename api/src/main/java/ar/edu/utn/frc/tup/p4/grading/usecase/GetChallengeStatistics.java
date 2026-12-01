package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeStatisticsProvider;
import ar.edu.utn.frc.tup.p4.grading.domain.stats.ChallengeStatistics;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import java.math.BigDecimal;
import java.util.Objects;
import java.util.UUID;

/**
 * Use case orchestrating the resolution of challenge statistics.
 */
public final class GetChallengeStatistics {

    /** Default technical score threshold used by deprecated approval metrics. */
    public static final BigDecimal DEFAULT_PASS_THRESHOLD = new BigDecimal("60.0");

    /** Default maximum number of most-failed tests to include in ranking. */
    public static final int DEFAULT_MAX_FAILED_TESTS = 10;

    /** Minimum allowed legacy threshold percentage. */
    private static final BigDecimal MIN_THRESHOLD = BigDecimal.ZERO;

    /** Maximum allowed legacy threshold percentage. */
    private static final BigDecimal MAX_THRESHOLD = new BigDecimal("100.0");

    /** Maximum allowed limit of ranked failed tests. */
    private static final int MAX_LIMIT = 100;

    /** Provider port for challenge statistics. */
    private final ChallengeStatisticsProvider provider;

    /**
     * Creates use case with the given provider port.
     *
     * @param statisticsProvider challenge statistics provider
     */
    public GetChallengeStatistics(final ChallengeStatisticsProvider statisticsProvider) {
        this.provider = Objects.requireNonNull(statisticsProvider, "statisticsProvider");
    }

    /**
     * Executes challenge statistics retrieval.
     *
     * @param testsRepo private tests repository in {@code owner/repo} format
     * @param testsPath relative path to {@code grading.yml}
     * @param passThreshold legacy technical score threshold (null defaults to 60.0)
     * @param maxFailedTests maximum number of failed tests in ranking (null or &lt;= 0 defaults to 10)
     * @param organizationId organization whose submissions are aggregated
     * @return challenge grading statistics
     */
    public ChallengeStatistics execute(final String testsRepo,
                                       final String testsPath,
                                       final BigDecimal passThreshold,
                                       final Integer maxFailedTests,
                                       final UUID organizationId) {
        Objects.requireNonNull(testsRepo, "testsRepo must not be null");
        Objects.requireNonNull(testsPath, "testsPath must not be null");

        final BigDecimal effectiveThreshold = passThreshold != null ? passThreshold : DEFAULT_PASS_THRESHOLD;
        if (effectiveThreshold.compareTo(MIN_THRESHOLD) < 0 || effectiveThreshold.compareTo(MAX_THRESHOLD) > 0) {
            throw new IllegalArgumentException("passThreshold must be between 0.0 and 100.0");
        }

        final int effectiveLimit = (maxFailedTests != null && maxFailedTests > 0)
                ? Math.min(maxFailedTests, MAX_LIMIT)
                : DEFAULT_MAX_FAILED_TESTS;

        return provider.getStatistics(
                TestsScope.normalizeRepo(testsRepo), testsPath, effectiveThreshold, effectiveLimit, organizationId);
    }
}
