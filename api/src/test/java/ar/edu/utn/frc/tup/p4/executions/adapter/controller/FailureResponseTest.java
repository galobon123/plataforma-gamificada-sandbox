package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.FailureCause;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * HU-12.2-T3 (D43): failure is { code, cause, retryable }. code is the stable snake_case code and cause a
 * fixed technical text per code, never the free text of an exception.
 */
class FailureResponseTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    @DisplayName("rejects null code in constructor")
    void constructorRejectsNullCode() {
        assertThatThrownBy(() -> new FailureResponse(null, "text", false))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("rejects null cause in constructor")
    void constructorRejectsNullCause() {
        assertThatThrownBy(() -> new FailureResponse("download_failed", null, false))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    @DisplayName("of() returns null when both result and failureCause are null")
    void ofReturnsNullWhenBothNull() {
        assertThat(FailureResponse.of(null, null)).isNull();
    }

    @Test
    @DisplayName("of() prioritizes failureCause over result cause")
    void ofPrioritizesFailureCause() {
        final String result = "{\"cause\":{\"code\":\"runner_failed\"}}";
        final FailureResponse failure = FailureResponse.of(result, FailureCause.INVALID_GRADING_CONFIG.wireValue());

        assertThat(failure).isNotNull();
        assertThat(failure.code()).isEqualTo("invalid_grading_config");
        assertThat(failure.cause()).isNotBlank().isNotEqualTo("invalid_grading_config");
        assertThat(failure.retryable()).isFalse();
    }

    @Test
    @DisplayName("of() resolves agent cause when failureCause is null")
    void ofResolvesAgentCauseWhenFailureCauseNull() {
        final String result = "{\"cause\":{\"code\":\"runner_unavailable\"}}";
        final FailureResponse failure = FailureResponse.of(result, null);

        assertThat(failure).isNotNull();
        assertThat(failure.code()).isEqualTo("runner_unavailable");
        assertThat(failure.cause()).isNotBlank().isNotEqualTo("runner_unavailable");
        assertThat(failure.retryable()).isTrue();
    }

    @Test
    @DisplayName("wall_clock_exceeded is retryable, as the Sandbox itself retries it automatically")
    void wallClockExceededIsRetryable() {
        final FailureResponse failure = FailureResponse.of("{\"cause\":{\"code\":\"wall_clock_exceeded\"}}", null);

        assertThat(failure.code()).isEqualTo("wall_clock_exceeded");
        assertThat(failure.retryable()).isTrue();
    }

    @Test
    @DisplayName("the web service causes have their own text and are not retryable")
    void webServiceCausesAreDescribedAndNotRetryable() {
        for (final String code : new String[] {"service_runner_unavailable", "service_process_survived"}) {
            final FailureResponse failure = FailureResponse.of("{\"cause\":{\"code\":\"" + code + "\"}}", null);

            assertThat(failure.code()).isEqualTo(code);
            assertThat(failure.cause()).as(code).isNotBlank().isNotEqualTo(code);
            assertThat(failure.retryable()).as(code).isFalse();
        }
    }

    @Test
    @DisplayName("the agent detail never reaches the response: cause is the fixed text of the code")
    void agentDetailIsNotExposed() {
        final String result = "{\"cause\":{\"code\":\"download_failed\","
                + "\"detail\":\"GET https://internal-host/tarball?token=secret failed\"}}";
        final FailureResponse failure = FailureResponse.of(result, null);

        assertThat(failure.cause()).doesNotContain("internal-host").doesNotContain("secret");
        assertThat(failure.cause()).isEqualTo(FailureResponse.of(null, "download_failed").cause());
    }

    @Test
    @DisplayName("every platform failure cause has its own text")
    void everyPlatformCauseHasText() {
        for (final FailureCause cause : FailureCause.values()) {
            final FailureResponse failure = FailureResponse.of(null, cause.wireValue());
            assertThat(failure.cause()).as(cause.wireValue()).isNotEqualTo(cause.wireValue());
        }
    }

    @Test
    @DisplayName("an unknown code keeps the code as cause")
    void unknownCodeFallsBackToCode() {
        final FailureResponse failure = FailureResponse.of("{\"cause\":{\"code\":\"some_new_code\"}}", null);

        assertThat(failure.code()).isEqualTo("some_new_code");
        assertThat(failure.cause()).isEqualTo("some_new_code");
        assertThat(failure.retryable()).isFalse();
    }

    @Test
    @DisplayName("serializes to json with code, cause and retryable")
    void serializesToJson() {
        final FailureResponse failure = new FailureResponse("invalid_grading_config", "Invalid config.", false);
        final JsonNode node = mapper.valueToTree(failure);

        assertThat(node.propertyNames()).containsExactly("code", "cause", "retryable");
        assertThat(node.get("code").asString()).isEqualTo("invalid_grading_config");
        assertThat(node.get("cause").asString()).isEqualTo("Invalid config.");
        assertThat(node.get("retryable").asBoolean()).isFalse();
    }
}
