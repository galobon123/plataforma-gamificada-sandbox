package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-12.2-T3: GET /executions/{id} exposes outcome (D51) and score_ratio (D50) next to score { earned, max }.
 */
class ExecutionResponseOutcomeTest {

    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Instant CREATED = Instant.parse("2026-10-19T10:00:00Z");
    private static final Instant COMPLETED = Instant.parse("2026-10-19T10:00:10Z");

    private final JsonMapper mapper = JsonMapper.builder().build();

    private static GradingJobView view(final String state, final String result, final String earned,
                                       final String max, final String failureCause) {
        return new GradingJobView(ID, state, result,
                earned == null ? null : new BigDecimal(earned), max == null ? null : new BigDecimal(max),
                null, List.of(), CREATED, null, COMPLETED, "att-1", "sha-1", "java21-junit", failureCause, null, null);
    }

    private static String agentResult(final String status) {
        return "{\"status\":\"" + status + "\"}";
    }

    @Test
    @DisplayName("a scored COMPLETED run is GRADED with score_ratio at four decimals")
    void completedRunIsGraded() {
        final ExecutionResponse response = ExecutionResponse.from(
                view("COMPLETED", agentResult("COMPLETED"), "87.50", "100", null));

        assertThat(response.outcome()).isEqualTo("GRADED");
        assertThat(response.scoreRatio()).isEqualByComparingTo("0.875").hasScaleOf(4);

        final JsonNode json = mapper.valueToTree(response);
        assertThat(json.get("outcome").asString()).isEqualTo("GRADED");
        assertThat(json.get("score_ratio").decimalValue()).isEqualByComparingTo("0.8750");
        assertThat(json.get("score").get("earned").decimalValue()).isEqualByComparingTo("87.50");
    }

    @Test
    @DisplayName("score_ratio rounds half up to four decimals")
    void scoreRatioRoundsHalfUp() {
        final ExecutionResponse response = ExecutionResponse.from(
                view("COMPLETED", agentResult("COMPLETED"), "2", "3", null));

        assertThat(response.scoreRatio()).isEqualByComparingTo("0.6667");
    }

    @ParameterizedTest
    @ValueSource(strings = {"TIMEOUT", "OOM"})
    @DisplayName("a scored TIMEOUT or MEMORY_LIMIT run is also GRADED")
    void scoredResourceLimitRunIsGraded(final String agentStatus) {
        final ExecutionResponse response = ExecutionResponse.from(
                view("COMPLETED", agentResult(agentStatus), "0", "100", null));

        assertThat(response.outcome()).isEqualTo("GRADED");
        assertThat(response.scoreRatio()).isEqualByComparingTo("0");
        assertThat(response.failure()).isNull();
    }

    @Test
    @DisplayName("INTERNAL_ERROR is ERROR with failure and without score_ratio")
    void internalErrorIsError() {
        final ExecutionResponse response = ExecutionResponse.from(
                view("INFRA_FAILED", null, null, null, "download_failed"));

        assertThat(response.status()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.outcome()).isEqualTo("ERROR");
        assertThat(response.scoreRatio()).isNull();
        assertThat(response.failure().code()).isEqualTo("download_failed");
    }

    @Test
    @DisplayName("an agent INFRA_ERROR is ERROR even when the job stored a score")
    void agentInfraErrorWithScoreIsStillError() {
        final String result = "{\"status\":\"INFRA_ERROR\",\"cause\":{\"code\":\"runner_failed\"}}";
        final ExecutionResponse response = ExecutionResponse.from(view("COMPLETED", result, "10", "100", null));

        assertThat(response.outcome()).isEqualTo("ERROR");
        assertThat(response.scoreRatio()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "DISPATCHED", "RUNNING"})
    @DisplayName("a run in flight has neither outcome nor score_ratio")
    void inFlightRunHasNoOutcome(final String state) {
        final JsonNode json = mapper.valueToTree(ExecutionResponse.from(view(state, null, null, null, null)));

        assertThat(json.has("outcome")).isFalse();
        assertThat(json.has("score_ratio")).isFalse();
    }

    @Test
    @DisplayName("a historical execution (files[]) has neither outcome nor score_ratio")
    void historicalExecutionHasNoOutcome() {
        final JsonNode json = mapper.valueToTree(new ExecutionResponse(ID.toString(), "COMPLETED", null));

        assertThat(json.has("outcome")).isFalse();
        assertThat(json.has("score_ratio")).isFalse();
    }
    @Test
    @DisplayName("result JSON with explicit NOT_APPLICABLE outcome is honored (HU-12.3-T4)")
    void resultWithNotApplicableOutcomeIsHonored() {
        final String result = "{\"status\":\"COMPLETED\",\"outcome\":\"NOT_APPLICABLE\"}";
        final ExecutionResponse response = ExecutionResponse.from(view("COMPLETED", result, null, null, null));

        assertThat(response.outcome()).isEqualTo("NOT_APPLICABLE");
        assertThat(response.scoreRatio()).isNull();
        assertThat(response.failure()).isNull();
    }
}
