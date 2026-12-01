package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import ar.edu.utn.frc.tup.p4.executions.domain.SuiteScore;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-8.4-T7: ExecutionResponse.from(GradingJobView) maps per-suite scores and test counts.
 */
class ExecutionResponseSuiteScoresTest {

    @Test
    void completedJobWithSuiteScoresMapsScoreAndCountsToEachSuite() {
        final UUID executionId = UUID.randomUUID();
        final String result = """
                {"status":"COMPLETED",
                 "suites":[{"id":"suite-a","status":"COMPLETED"},{"id":"suite-b","status":"COMPLETED"}],
                 "tests":[]}""";
        final List<SuiteScore> suiteScores = List.of(
                new SuiteScore("suite-a", new BigDecimal("50.00"), new BigDecimal("50.00"), 5, 5),
                new SuiteScore("suite-b", new BigDecimal("30.00"), new BigDecimal("50.00"), 3, 5)
        );
        final GradingJobView view = new GradingJobView(
                executionId, "COMPLETED", result, new BigDecimal("80.00"), new BigDecimal("100.00"),
                null, suiteScores
        );

        final ExecutionResponse response = ExecutionResponse.from(view);

        assertThat(response.suites()).hasSize(2);

        final SuiteResponse suiteA = response.suites().get(0);
        assertThat(suiteA.id()).isEqualTo("suite-a");
        assertThat(suiteA.score()).isEqualTo(new ScoreResponse(new BigDecimal("50.00"), new BigDecimal("50.00")));
        assertThat(suiteA.passedTests()).isEqualTo(5);
        assertThat(suiteA.totalTests()).isEqualTo(5);

        final SuiteResponse suiteB = response.suites().get(1);
        assertThat(suiteB.id()).isEqualTo("suite-b");
        assertThat(suiteB.score()).isEqualTo(new ScoreResponse(new BigDecimal("30.00"), new BigDecimal("50.00")));
        assertThat(suiteB.passedTests()).isEqualTo(3);
        assertThat(suiteB.totalTests()).isEqualTo(5);
    }

    @Test
    void suiteWithoutAvailableScoreHasNullScoreAndCounts() {
        final UUID executionId = UUID.randomUUID();
        final String result = """
                {"status":"COMPLETED",
                 "suites":[{"id":"suite-a","status":"COMPLETED"}],
                 "tests":[]}""";
        final GradingJobView view = new GradingJobView(
                executionId, "COMPLETED", result, new BigDecimal("50.00"), new BigDecimal("50.00"),
                null, null
        );

        final ExecutionResponse response = ExecutionResponse.from(view);

        assertThat(response.suites()).hasSize(1);
        final SuiteResponse suite = response.suites().get(0);
        assertThat(suite.id()).isEqualTo("suite-a");
        assertThat(suite.score()).isNull();
        assertThat(suite.passedTests()).isNull();
        assertThat(suite.totalTests()).isNull();
    }
}
