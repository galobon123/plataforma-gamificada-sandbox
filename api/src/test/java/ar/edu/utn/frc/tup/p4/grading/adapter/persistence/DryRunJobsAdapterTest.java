package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.DryRunSuiteScore;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunView;
import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository.DryRunRow;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Reads a dry-run and recomputes the score of each suite (HU-9.2-T6). The
 * repository is mocked; the parser and the scoring are the real ones.
 */
class DryRunJobsAdapterTest {

    private static final UUID ORGANIZATION_ID = UUID.fromString("22222222-2222-4222-8222-222222222222");

    private static final UUID DRY_RUN_ID = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");
    private static final String SHA_256 = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08";
    private static final Instant CREATED_AT = Instant.parse("2026-10-16T14:03:11Z");
    private static final Instant COMPLETED_AT = Instant.parse("2026-10-16T14:04:02Z");
    private static final String COMPLETED = "COMPLETED";

    /** Three suites worth 30, 40 and 30 points, as stored by the dispatch. */
    private static final String CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\",\"suites\":["
            + suite("base-tests", 30, "ar.edu.utn.dijkstra.BasicDijkstraTest") + ","
            + suite("complex-graphs", 40, "ar.edu.utn.dijkstra.ComplexGraphTest") + ","
            + suite("stress-suite", 30, "ar.edu.utn.dijkstra.StressPerformanceTest") + "]}";

    private final GradingJobRepository repository = mock(GradingJobRepository.class);
    private final ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver resolver = org.mockito.Mockito.mock(
            ar.edu.utn.frc.tup.p4.grading.usecase.PipelineTargetResolver.class);
    private final DryRunJobsAdapter adapter = new DryRunJobsAdapter(repository, GradingProfileFixtures.parser(),
            resolver, mock(ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog.class));

    private static String suite(final String id, final int points, final String testClass) {
        return "{\"id\":\"" + id + "\",\"name\":\"" + id + "\",\"points\":" + points
                + ",\"select\":{\"classes\":[\"" + testClass + "\"]},\"scoring\":\"proportional\"}";
    }

    /** base-tests 2/2, complex-graphs 2/2 and stress-suite 0/3. */
    private static String result(final String status) {
        return "{\"status\":\"" + status + "\",\"compilation\":{\"status\":\"OK\"},\"suites\":["
                + reported("base-tests", "ar.edu.utn.dijkstra.BasicDijkstraTest", "a", "b") + ","
                + reported("complex-graphs", "ar.edu.utn.dijkstra.ComplexGraphTest", "a", "b") + ","
                + reported("stress-suite", "ar.edu.utn.dijkstra.StressPerformanceTest", "a", "b", "c")
                + "],\"tests\":["
                + test("base-tests", "ar.edu.utn.dijkstra.BasicDijkstraTest", "a", "PASSED") + ","
                + test("base-tests", "ar.edu.utn.dijkstra.BasicDijkstraTest", "b", "PASSED") + ","
                + test("complex-graphs", "ar.edu.utn.dijkstra.ComplexGraphTest", "a", "PASSED") + ","
                + test("complex-graphs", "ar.edu.utn.dijkstra.ComplexGraphTest", "b", "PASSED") + ","
                + test("stress-suite", "ar.edu.utn.dijkstra.StressPerformanceTest", "a", "FAILED") + ","
                + test("stress-suite", "ar.edu.utn.dijkstra.StressPerformanceTest", "b", "FAILED") + ","
                + test("stress-suite", "ar.edu.utn.dijkstra.StressPerformanceTest", "c", "FAILED") + "]}";
    }

    private static String reported(final String id, final String testClass, final String... methods) {
        final StringBuilder discovered = new StringBuilder();
        for (final String method : methods) {
            if (!discovered.isEmpty()) {
                discovered.append(',');
            }
            discovered.append("{\"class_name\":\"").append(testClass)
                    .append("\",\"method_name\":\"").append(method).append("\"}");
        }
        return "{\"id\":\"" + id + "\",\"status\":\"COMPLETED\",\"discovered\":[" + discovered + "]}";
    }

    private static String test(final String suite, final String testClass, final String method,
                               final String status) {
        return "{\"suite\":\"" + suite + "\",\"class_name\":\"" + testClass + "\",\"method_name\":\""
                + method + "\",\"tags\":[],\"status\":\"" + status + "\"}";
    }

    private void storedRow(final String state, final String resultJson, final String config) {
        final DryRunRow row = mock(DryRunRow.class);
        when(row.getExecutionId()).thenReturn(DRY_RUN_ID);
        when(row.getState()).thenReturn(state);
        when(row.getResult()).thenReturn(resultJson);
        when(row.getScoreEarned()).thenReturn(resultJson == null ? null : new BigDecimal("70.00"));
        when(row.getScoreMax()).thenReturn(resultJson == null ? null : new BigDecimal("100.00"));
        when(row.getConfigSha256()).thenReturn(SHA_256);
        when(row.getCreatedAt()).thenReturn(CREATED_AT);
        when(row.getCompletedAt()).thenReturn(resultJson == null ? null : COMPLETED_AT);
        when(row.getGradingConfig()).thenReturn(config);
        when(row.getRequestedBy()).thenReturn("prof-author");
        when(row.getFailureCause()).thenReturn("invalid_grading_config");
        when(repository.findDryRunByIdAndOrganizationId(DRY_RUN_ID, ORGANIZATION_ID)).thenReturn(Optional.of(row));
    }

    private DryRunView read() {
        return adapter.findById(DRY_RUN_ID, ORGANIZATION_ID).orElseThrow();
    }

    @Test
    @DisplayName("maps the stored columns of the dry-run")
    void mapsTheStoredRow() {
        storedRow(COMPLETED, result(COMPLETED), CONFIG);

        final DryRunView view = read();

        assertThat(view.dryRunId()).isEqualTo(DRY_RUN_ID);
        assertThat(view.state()).isEqualTo(COMPLETED);
        assertThat(view.configSha256()).isEqualTo(SHA_256);
        assertThat(view.createdAt()).isEqualTo(CREATED_AT);
        assertThat(view.completedAt()).isEqualTo(COMPLETED_AT);
        assertThat(view.requestedBy()).isEqualTo("prof-author");
        assertThat(view.failureCause()).isEqualTo("invalid_grading_config");
        assertThat(view.outcome().result()).isEqualTo(result(COMPLETED));
        assertThat(view.outcome().scoreEarned()).isEqualByComparingTo("70");
        assertThat(view.outcome().scoreMax()).isEqualByComparingTo("100");
    }

    @Test
    @DisplayName("maps null failureCause when the row has no failure cause")
    void mapsNullFailureCause() {
        storedRow(COMPLETED, result(COMPLETED), CONFIG);
        when(repository.findDryRunByIdAndOrganizationId(DRY_RUN_ID, ORGANIZATION_ID).orElseThrow().getFailureCause())
                .thenReturn(null);

        final DryRunView view = read();

        assertThat(view.failureCause()).isNull();
    }

    @Test
    @DisplayName("recomputes the exact score of every suite of a completed dry-run")
    void recomputesTheScoreOfEachSuite() {
        storedRow(COMPLETED, result(COMPLETED), CONFIG);

        assertThat(read().outcome().suiteScores()).containsExactly(
                new DryRunSuiteScore("base-tests", new BigDecimal("30.00"), new BigDecimal("30.00"), 2, 2),
                new DryRunSuiteScore("complex-graphs", new BigDecimal("40.00"), new BigDecimal("40.00"), 2, 2),
                new DryRunSuiteScore("stress-suite", new BigDecimal("0.00"), new BigDecimal("30.00"), 0, 3));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "DISPATCHED", "RUNNING", "INFRA_FAILED", "TIMED_OUT"})
    @DisplayName("does not recompute while the job is not COMPLETED")
    void noSuiteScoresBeforeCompletion(final String state) {
        storedRow(state, null, CONFIG);

        assertThat(read().outcome().suiteScores()).isEmpty();
    }

    @Test
    @DisplayName("does not recompute when the agent reported INFRA_ERROR")
    void noSuiteScoresForAnUnscoredResult() {
        storedRow(COMPLETED, result("INFRA_ERROR"), CONFIG);

        assertThat(read().outcome().suiteScores()).isEmpty();
    }

    @Test
    @DisplayName("does not recompute without a stored grading_config")
    void noSuiteScoresWithoutAConfig() {
        storedRow(COMPLETED, result(COMPLETED), null);

        assertThat(read().outcome().suiteScores()).isEmpty();
    }

    @Test
    @DisplayName("omits the suite scores when the stored config no longer parses")
    void noSuiteScoresWhenTheConfigDoesNotParse() {
        storedRow(COMPLETED, result(COMPLETED), "{\"schemaVersion\":1,\"suites\":");

        assertThat(read().outcome().suiteScores()).isEmpty();
    }

    @Test
    @DisplayName("refuses the accept with the unsupported-profile response when the profile is not in the catalog")
    void insertingForAMissingProfileFailsTheAccept() {
        final ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs inputs =
                new ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs(
                        new ar.edu.utn.frc.tup.p4.executions.domain.RepoRef("org/student", "a".repeat(40)),
                        new ar.edu.utn.frc.tup.p4.executions.domain.RepoRef("org/tests", "b".repeat(40)),
                        "tests/generated");
        final ar.edu.utn.frc.tup.p4.executions.domain.DryRunDraft draft =
                new ar.edu.utn.frc.tup.p4.executions.domain.DryRunDraft(DRY_RUN_ID, "gone", inputs, "{}",
                        SHA_256, "teacher-1", ORGANIZATION_ID);

        assertThatThrownBy(() -> adapter.insertPending(draft))
                .isInstanceOfSatisfying(ar.edu.utn.frc.tup.p4.shared.errors.ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getCode())
                            .isEqualTo(ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode.SANDBOX_UNSUPPORTED_LANGUAGE);
                });
        verify(repository, never()).save(any());
    }

    @Test
    @DisplayName("is empty when no dry-run has that id")
    void emptyWhenTheRowIsMissing() {
        when(repository.findDryRunByIdAndOrganizationId(DRY_RUN_ID, ORGANIZATION_ID)).thenReturn(Optional.empty());

        assertThat(adapter.findById(DRY_RUN_ID, ORGANIZATION_ID)).isEmpty();
    }
}
