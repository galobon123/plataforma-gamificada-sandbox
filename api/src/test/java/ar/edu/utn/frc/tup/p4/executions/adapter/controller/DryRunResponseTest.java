package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.DryRunOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunSuiteScore;
import ar.edu.utn.frc.tup.p4.executions.domain.DryRunView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The GET of a dry-run (HU-9.2-T6): one public status per row of the state
 * table, flat snake_case keys, and no null field in the body.
 */
class DryRunResponseTest {

    private static final UUID DRY_RUN_ID = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");
    private static final String SHA_256 = "9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08";
    private static final Instant CREATED_AT = Instant.parse("2026-10-16T14:03:11.123456Z");
    private static final Instant COMPLETED_AT = Instant.parse("2026-10-16T14:04:02.987Z");
    private static final String COMPLETED = "COMPLETED";
    private static final List<String> BASE_KEYS = List.of("dry_run_id", "status", "config_sha256", "created_at");

    /** Jackson 3, the family Spring MVC uses to serve HTTP. */
    private final JsonMapper mapper = JsonMapper.builder().build();

    private static String result(final String status) {
        return "{\"status\":\"" + status + "\",\"compilation\":{\"status\":\"OK\"},"
                + "\"suites\":[{\"id\":\"base-tests\",\"status\":\"COMPLETED\"},"
                + "{\"id\":\"stress-suite\",\"status\":\"TIMEOUT\"}],"
                + "\"tests\":[{\"suite\":\"base-tests\",\"class_name\":\"a.BasicTest\",\"method_name\":\"t1\","
                + "\"tags\":[],\"status\":\"PASSED\",\"message\":\"secret\"}],"
                + "\"stdout\":\"out\",\"stderr\":\"err\",\"evidence\":{\"x\":1}}";
    }

    private static DryRunView view(final String state, final String resultJson, final boolean ended) {
        return view(state, resultJson, ended, null);
    }

    private static DryRunView view(final String state, final String resultJson, final boolean ended,
                                   final String failureCause) {
        final boolean scored = resultJson != null && !resultJson.contains("INFRA_ERROR");
        return new DryRunView(DRY_RUN_ID, state, SHA_256, CREATED_AT, ended ? COMPLETED_AT : null,
                "prof-1",
                new DryRunOutcome(resultJson,
                        scored ? new BigDecimal("30.00") : null, scored ? new BigDecimal("100.00") : null,
                        List.of(new DryRunSuiteScore("base-tests", new BigDecimal("30.00"),
                                new BigDecimal("30.00"), 2, 2))),
                failureCause);
    }

    private JsonNode json(final DryRunView view) {
        return mapper.valueToTree(DryRunResponse.from(view));
    }

    private static List<String> keys(final JsonNode node) {
        return new ArrayList<>(node.propertyNames());
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"PENDING, QUEUED", "DISPATCHED, QUEUED", "RUNNING, RUNNING"})
    @DisplayName("in flight: only the base fields")
    void inFlightCarriesOnlyTheBase(final String state, final String status) {
        final JsonNode body = json(view(state, null, false));

        assertThat(body.get("status").asString()).isEqualTo(status);
        assertThat(keys(body)).containsExactlyInAnyOrderElementsOf(BASE_KEYS);
    }

    @ParameterizedTest(name = "{0} -> INTERNAL_ERROR")
    @CsvSource({"INFRA_FAILED", "TIMED_OUT"})
    @DisplayName("an infrastructure failure is INTERNAL_ERROR with completed_at and no score")
    void infraFailureIsInternalError(final String state) {
        final JsonNode body = json(view(state, null, true));

        assertThat(body.get("status").asString()).isEqualTo("INTERNAL_ERROR");
        assertThat(keys(body)).containsExactlyInAnyOrder("dry_run_id", "status", "config_sha256", "created_at",
                "completed_at");
    }

    @Test
    @DisplayName("COMPLETED carries score, compilation, suites with their score, and tests")
    void completedCarriesTheWholeGrade() {
        final JsonNode body = json(view(COMPLETED, result(COMPLETED), true));

        assertThat(body.get("status").asString()).isEqualTo(COMPLETED);
        assertThat(keys(body)).containsExactlyInAnyOrder("dry_run_id", "status", "config_sha256", "created_at",
                "completed_at", "score", "compilation", "suites", "tests");
        assertThat(body.get("score").get("earned").decimalValue()).isEqualByComparingTo("30");
        assertThat(body.get("score").get("max").decimalValue()).isEqualByComparingTo("100");
        assertThat(body.get("compilation").get("status").asString()).isEqualTo("OK");

        final JsonNode scoredSuite = body.get("suites").get(0);
        assertThat(scoredSuite.get("id").asString()).isEqualTo("base-tests");
        assertThat(scoredSuite.get("status").asString()).isEqualTo(COMPLETED);
        assertThat(scoredSuite.get("score").get("earned").decimalValue()).isEqualByComparingTo("30");
        assertThat(scoredSuite.get("score").get("max").decimalValue()).isEqualByComparingTo("30");
        assertThat(scoredSuite.get("passed_tests").asInt()).isEqualTo(2);
        assertThat(scoredSuite.get("total_tests").asInt()).isEqualTo(2);

        final JsonNode test = body.get("tests").get(0);
        assertThat(keys(test)).containsExactlyInAnyOrder("suite", "class_name", "method_name", "tags", "status");
    }

    @Test
    @DisplayName("a discovered test that never ran travels as NOT_RUN")
    void aTestThatNeverRanIsPublishedAsNotRun() {
        final String result = "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"},"
                + "\"suites\":[{\"id\":\"base-tests\",\"status\":\"TIMEOUT\",\"discovered\":"
                + "[{\"class_name\":\"a.BasicTest\",\"method_name\":\"t1\"}]}],\"tests\":[]}";

        final JsonNode test = json(view(COMPLETED, result, true)).get("tests").get(0);

        assertThat(test.get("suite").asString()).isEqualTo("base-tests");
        assertThat(test.get("method_name").asString()).isEqualTo("t1");
        assertThat(test.get("status").asString()).isEqualTo("NOT_RUN");
    }

    @Test
    @DisplayName("a suite without a recomputed score keeps only its id and status")
    void suiteWithoutScoreKeepsIdAndStatus() {
        final JsonNode unscored = json(view(COMPLETED, result(COMPLETED), true)).get("suites").get(1);

        assertThat(keys(unscored)).containsExactlyInAnyOrder("id", "status");
        assertThat(unscored.get("status").asString()).isEqualTo("TIMEOUT");
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"TIMEOUT, TIMEOUT", "OOM, MEMORY_LIMIT"})
    @DisplayName("TIMEOUT and OOM carry the score but no detail")
    void timeoutAndOomCarryOnlyTheScore(final String agentStatus, final String status) {
        final JsonNode body = json(view(COMPLETED, result(agentStatus), true));

        assertThat(body.get("status").asString()).isEqualTo(status);
        assertThat(keys(body)).containsExactlyInAnyOrder("dry_run_id", "status", "config_sha256", "created_at",
                "completed_at", "score");
    }

    @Test
    @DisplayName("an INFRA_ERROR report is INTERNAL_ERROR without a score")
    void infraErrorReportIsInternalError() {
        final JsonNode body = json(view(COMPLETED, result("INFRA_ERROR"), true));

        assertThat(body.get("status").asString()).isEqualTo("INTERNAL_ERROR");
        assertThat(keys(body)).doesNotContain("score", "suites", "tests", "compilation");
    }

    @Test
    @DisplayName("a COMPLETED job without a readable report is INTERNAL_ERROR")
    void missingReportIsInternalError() {
        final JsonNode body = json(view(COMPLETED, null, true));

        assertThat(body.get("status").asString()).isEqualTo("INTERNAL_ERROR");
    }

    @Test
    @DisplayName("echoes the id and the SHA-256, and writes UTC instants in seconds")
    void baseFieldsAndInstants() {
        final JsonNode body = json(view(COMPLETED, result(COMPLETED), true));

        assertThat(body.get("dry_run_id").asString()).isEqualTo(DRY_RUN_ID.toString());
        assertThat(body.get("config_sha256").asString()).isEqualTo(SHA_256);
        assertThat(body.get("created_at").asString()).isEqualTo("2026-10-16T14:03:11Z");
        assertThat(body.get("completed_at").asString()).isEqualTo("2026-10-16T14:04:02Z");
    }

    @Test
    @DisplayName("an INTERNAL_ERROR dry-run with invalid_grading_config failure cause exposes failure")
    void internalErrorExposesInvalidGradingConfigFailure() {
        final JsonNode body = json(view("INFRA_FAILED", null, true, "invalid_grading_config"));

        assertThat(body.get("status").asString()).isEqualTo("INTERNAL_ERROR");
        assertThat(body.has("failure")).isTrue();
        assertThat(body.get("failure").get("code").asString()).isEqualTo("invalid_grading_config");
        assertThat(body.get("failure").get("retryable").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("an INTERNAL_ERROR dry-run with download_failed failure cause exposes retryable failure")
    void internalErrorExposesDownloadFailedFailure() {
        final JsonNode body = json(view("INFRA_FAILED", null, true, "download_failed"));

        assertThat(body.get("status").asString()).isEqualTo("INTERNAL_ERROR");
        assertThat(body.has("failure")).isTrue();
        assertThat(body.get("failure").get("code").asString()).isEqualTo("download_failed");
        assertThat(body.get("failure").get("retryable").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("never carries stdout, stderr, evidence, a message or the job id")
    void neverLeaksTheRawReport() {
        final String body = json(view(COMPLETED, result(COMPLETED), true)).toString();

        assertThat(body).doesNotContain("stdout", "stderr", "evidence", "message", "secret", "job_id");
    }
}
