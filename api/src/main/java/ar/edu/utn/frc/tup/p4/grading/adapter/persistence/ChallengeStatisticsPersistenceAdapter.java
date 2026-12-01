package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.adapter.AgentResultReader;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeStatisticsProvider;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedResult;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.NormalizedTest;
import ar.edu.utn.frc.tup.p4.grading.domain.stats.ChallengeStatistics;
import ar.edu.utn.frc.tup.p4.grading.domain.stats.FailedTestStatistic;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Persistence adapter providing challenge statistics backed by {@code grading_job}.
 * Reuses the composite index {@code idx_grading_job_organization_challenge} (V47).
 */
@Component
public class ChallengeStatisticsPersistenceAdapter implements ChallengeStatisticsProvider {

    /** Scale for the legacy approval rate ratio. */
    private static final int RATE_SCALE = 4;

    /** Scale for the score decimal values. */
    private static final int SCORE_SCALE = 2;

    /**
     * Maximum number of job results read to rank the most-failed tests. It is
     * reported in the response so the reader knows when the ranking covers only
     * the newest submissions.
     */
    private static final int MAX_RESULTS_SCAN = 1000;

    /**
     * Aggregation query for general submission counts and average score.
     * Uses idx_grading_job_organization_challenge (organization_id, tests_repo, tests_path, is_dry_run, created_at).
     */
    private static final String AGGREGATE_QUERY = """
            SELECT
                COUNT(*) AS total_submissions,
                COUNT(CASE
                    WHEN state = 'COMPLETED'
                    THEN 1
                END) AS completed_submissions,
                COUNT(CASE
                    WHEN state = 'COMPLETED'
                     AND score_earned IS NOT NULL
                    THEN 1
                END) AS graded_submissions,
                COUNT(CASE
                    WHEN state = 'COMPLETED'
                     AND score_earned IS NOT NULL
                     AND score_max IS NOT NULL
                     AND score_max > 0
                     AND score_earned >= (score_max * ? / 100.0)
                    THEN 1
                END) AS approved_submissions,
                AVG(CASE
                    WHEN state = 'COMPLETED'
                     AND score_earned IS NOT NULL
                    THEN score_earned
                END) AS average_score
            FROM grading_job
            WHERE organization_id = ?
              AND tests_repo = ?
              AND tests_path = ?
              AND is_dry_run = false
            """;

    /**
     * Query retrieving, for the newest real submissions of the challenge, only the
     * {@code tests} array of the stored result: stdout, stderr and reports never
     * leave the database.
     */
    private static final String FAILED_TESTS_RESULTS_QUERY = """
            SELECT jsonb_build_object('tests', result -> 'tests')::text
            FROM grading_job
            WHERE organization_id = ?
              AND tests_repo = ?
              AND tests_path = ?
              AND is_dry_run = false
              AND result IS NOT NULL
            ORDER BY job_id DESC
            LIMIT ?
            """;

    /** JDBC template executing native SQL queries against grading_job. */
    private final JdbcTemplate jdbcTemplate;

    /**
     * Creates adapter with required JDBC template.
     *
     * @param template JDBC template
     */
    public ChallengeStatisticsPersistenceAdapter(final JdbcTemplate template) {
        this.jdbcTemplate = Objects.requireNonNull(template, "template");
    }

    /** {@inheritDoc} */
    @Override
    public ChallengeStatistics getStatistics(final String testsRepo,
                                             final String testsPath,
                                             final BigDecimal passThreshold,
                                             final int maxFailedTests,
                                             final UUID organizationId) {
        Objects.requireNonNull(testsRepo, "testsRepo");
        Objects.requireNonNull(testsPath, "testsPath");
        Objects.requireNonNull(passThreshold, "passThreshold");
        Objects.requireNonNull(organizationId, "organizationId");
        final String repo = TestsScope.normalizeRepo(testsRepo);

        final AggregatedMetrics metrics = jdbcTemplate.queryForObject(
                AGGREGATE_QUERY,
                (rs, rowNum) -> mapMetrics(rs),
                passThreshold, organizationId, repo, testsPath
        );

        final long total = metrics != null ? metrics.totalSubmissions() : 0;
        final long completed = metrics != null ? metrics.completedSubmissions() : 0;
        final long approved = metrics != null ? metrics.approvedSubmissions() : 0;
        final long graded = metrics != null ? metrics.gradedSubmissions() : 0;
        final BigDecimal rawAvgScore = metrics != null ? metrics.averageScore() : null;

        final BigDecimal approvalRate = graded > 0
                ? BigDecimal.valueOf(approved).divide(BigDecimal.valueOf(graded), RATE_SCALE, RoundingMode.HALF_UP)
                : null;

        final BigDecimal averageScore = (graded > 0 && rawAvgScore != null)
                ? rawAvgScore.setScale(SCORE_SCALE, RoundingMode.HALF_UP)
                : null;

        final List<String> scannedResults = total > 0
                ? readNewestResults(organizationId, repo, testsPath)
                : List.of();
        final List<FailedTestStatistic> mostFailedTests = rankMostFailedTests(scannedResults, maxFailedTests);

        return new ChallengeStatistics(
                repo,
                testsPath,
                total,
                completed,
                graded,
                approved,
                approvalRate,
                averageScore,
                scannedResults.size(),
                MAX_RESULTS_SCAN,
                mostFailedTests
        );
    }

    private static AggregatedMetrics mapMetrics(final ResultSet rs) throws SQLException {
        final long total = rs.getLong("total_submissions");
        final long completed = rs.getLong("completed_submissions");
        final long graded = rs.getLong("graded_submissions");
        final long approved = rs.getLong("approved_submissions");
        final BigDecimal avg = rs.getBigDecimal("average_score");
        return new AggregatedMetrics(total, completed, graded, approved, avg);
    }

    private List<String> readNewestResults(final UUID organizationId, final String testsRepo,
                                           final String testsPath) {
        return jdbcTemplate.queryForList(
                FAILED_TESTS_RESULTS_QUERY,
                String.class,
                organizationId,
                testsRepo,
                testsPath,
                MAX_RESULTS_SCAN
        );
    }

    private static List<FailedTestStatistic> rankMostFailedTests(final List<String> results, final int limit) {
        final Map<TestKey, Long> failureCounts = new HashMap<>();

        for (final String resultJson : results) {
            recordFailures(resultJson, failureCounts);
        }

        return failureCounts.entrySet().stream()
                .map(entry -> new FailedTestStatistic(
                        entry.getKey().className(),
                        entry.getKey().methodName(),
                        entry.getKey().suite(),
                        entry.getValue()))
                .sorted(Comparator
                        .comparingLong(FailedTestStatistic::failureCount).reversed()
                        .thenComparing(FailedTestStatistic::className)
                        .thenComparing(FailedTestStatistic::methodName))
                .limit(limit)
                .toList();
    }

    private static void recordFailures(final String resultJson, final Map<TestKey, Long> failureCounts) {
        final NormalizedResult normalized = AgentResultReader.normalized(resultJson);
        final Set<TestKey> failedInSubmission = new HashSet<>();

        for (final NormalizedTest test : normalized.tests()) {
            if (test.status().isFailure()) {
                failedInSubmission.add(new TestKey(test.className(), test.methodName(), test.suite()));
            }
        }

        for (final TestKey key : failedInSubmission) {
            failureCounts.merge(key, 1L, Long::sum);
        }
    }

    private record AggregatedMetrics(
            long totalSubmissions,
            long completedSubmissions,
            long gradedSubmissions,
            long approvedSubmissions,
            BigDecimal averageScore
    ) {
    }

    private record TestKey(String className, String methodName, String suite) {
    }
}
