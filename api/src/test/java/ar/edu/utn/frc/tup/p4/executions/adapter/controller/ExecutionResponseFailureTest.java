package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-12.1-T2 and HU-12.2-T3: ExecutionResponse exposes failure: { code, cause, retryable } when status is INTERNAL_ERROR.
 */
class ExecutionResponseFailureTest {

    private static final UUID ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final Instant CREATED = Instant.parse("2026-10-19T10:00:00Z");
    private static final Instant COMPLETED = Instant.parse("2026-10-19T10:00:10Z");

    private final JsonMapper mapper = JsonMapper.builder().build();

    private static GradingJobView view(final String state, final String result, final String failureCause) {
        return new GradingJobView(ID, state, result, null, null, null, List.of(),
                CREATED, null, COMPLETED, "att-1", "sha-1", "java21-junit", failureCause, null, null);
    }

    @Test
    @DisplayName("invalid_grading_config in failureCause maps to failure with retryable: false")
    void invalidGradingConfigIsNonRetryableFailure() {
        final GradingJobView view = view("INFRA_FAILED", null, "invalid_grading_config");
        final ExecutionResponse response = ExecutionResponse.from(view);

        assertThat(response.status()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.failure()).isNotNull();
        assertThat(response.failure().code()).isEqualTo("invalid_grading_config");
        assertThat(response.failure().retryable()).isFalse();

        final JsonNode json = mapper.valueToTree(response);
        assertThat(json.has("failure")).isTrue();
        assertThat(json.get("failure").get("code").asString()).isEqualTo("invalid_grading_config");
        assertThat(json.get("failure").get("retryable").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("download_failed in failureCause maps to failure with retryable: true")
    void downloadFailedIsRetryableFailure() {
        final GradingJobView view = view("INFRA_FAILED", null, "download_failed");
        final ExecutionResponse response = ExecutionResponse.from(view);

        assertThat(response.status()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.failure()).isNotNull();
        assertThat(response.failure().code()).isEqualTo("download_failed");
        assertThat(response.failure().retryable()).isTrue();

        final JsonNode json = mapper.valueToTree(response);
        assertThat(json.has("failure")).isTrue();
        assertThat(json.get("failure").get("code").asString()).isEqualTo("download_failed");
        assertThat(json.get("failure").get("retryable").asBoolean()).isTrue();
    }

    @Test
    @DisplayName("agent cause code from result JSON is extracted when failureCause is null")
    void agentCauseCodeExtractedFromResult() {
        final String result = "{\"status\":\"INFRA_ERROR\",\"cause\":{\"code\":\"agent_disk_full\"}}";
        final GradingJobView view = view("COMPLETED", result, null);
        final ExecutionResponse response = ExecutionResponse.from(view);

        assertThat(response.status()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.failure()).isNotNull();
        assertThat(response.failure().code()).isEqualTo("agent_disk_full");
        assertThat(response.failure().retryable()).isFalse();

        final JsonNode json = mapper.valueToTree(response);
        assertThat(json.has("failure")).isTrue();
        assertThat(json.get("failure").get("code").asString()).isEqualTo("agent_disk_full");
        assertThat(json.get("failure").get("retryable").asBoolean()).isFalse();
    }

    @Test
    @DisplayName("failure is null when status is INTERNAL_ERROR but no cause is known")
    void unknownFailureIsOmitted() {
        final GradingJobView view = view("INFRA_FAILED", null, null);
        final ExecutionResponse response = ExecutionResponse.from(view);

        assertThat(response.status()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.failure()).isNull();

        final JsonNode json = mapper.valueToTree(response);
        assertThat(json.has("failure")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "DISPATCHED", "RUNNING"})
    @DisplayName("failure is null for in-flight states even if failureCause is populated")
    void inFlightStatesOmitFailure(final String state) {
        final GradingJobView view = view(state, null, "invalid_grading_config");
        final ExecutionResponse response = ExecutionResponse.from(view);

        assertThat(response.failure()).isNull();
        final JsonNode json = mapper.valueToTree(response);
        assertThat(json.has("failure")).isFalse();
    }

    @Test
    @DisplayName("failure is null for COMPLETED status")
    void completedStateOmitsFailure() {
        final String result = "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"}}";
        final GradingJobView view = view("COMPLETED", result, null);
        final ExecutionResponse response = ExecutionResponse.from(view);

        assertThat(response.status()).isEqualTo("COMPLETED");
        assertThat(response.failure()).isNull();
        final JsonNode json = mapper.valueToTree(response);
        assertThat(json.has("failure")).isFalse();
    }
}
