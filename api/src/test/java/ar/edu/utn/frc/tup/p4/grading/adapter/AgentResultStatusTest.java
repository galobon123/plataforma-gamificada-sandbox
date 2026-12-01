package ar.edu.utn.frc.tup.p4.grading.adapter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The agent status inside a job result: readability and what is scored.
 */
class AgentResultStatusTest {

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "not json", "{\"status\":", "{} trailing", "[]", "42"})
    @DisplayName("anything that is not exactly one JSON object is not readable")
    void notReadable(final String json) {
        assertThat(AgentResultStatus.isReadable(json)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"status\":\"COMPLETED\"}", " {\"status\":\"x\"} "})
    @DisplayName("one JSON object is readable, whatever its status")
    void readable(final String json) {
        assertThat(AgentResultStatus.isReadable(json)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "TIMEOUT", "OOM"})
    @DisplayName("COMPLETED, TIMEOUT and OOM are scored (D1)")
    void scoredStatuses(final String status) {
        assertThat(AgentResultStatus.isScored("{\"status\":\"" + status + "\"}")).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"{\"status\":\"INFRA_ERROR\"}", "{\"status\":\"weird\"}", "{}", "not json", ""})
    @DisplayName("INFRA_ERROR, unknown, missing or unreadable statuses are not scored")
    void unscoredStatuses(final String json) {
        assertThat(AgentResultStatus.isScored(json)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"runner_unavailable", "download_failed", "result_not_delivered",
            "run_folder_unavailable", "wall_clock_exceeded"})
    @DisplayName("#555: an INFRA_ERROR with a retryable cause may be retried once")
    void retryableCauses(final String code) {
        assertThat(AgentResultStatus.isRetryableInfraError(infraError(code))).isTrue();
        assertThat(AgentResultStatus.causeCodeOf(infraError(code))).isEqualTo(code);
    }

    @ParameterizedTest
    @ValueSource(strings = {"internal_error", "manifest_rejected", "runner_failed", "results_missing",
            "tests_archive_rejected", "source_archive_rejected", "RUNNER_UNAVAILABLE", ""})
    @DisplayName("#555: any other cause is final from the first INFRA_ERROR")
    void nonRetryableCauses(final String code) {
        assertThat(AgentResultStatus.isRetryableInfraError(infraError(code))).isFalse();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"{\"status\":\"INFRA_ERROR\"}", "{\"status\":\"INFRA_ERROR\",\"cause\":{}}",
            "{\"status\":\"INFRA_ERROR\",\"cause\":\"runner_unavailable\"}",
            "{\"status\":\"COMPLETED\",\"cause\":{\"code\":\"runner_unavailable\"}}",
            "{\"status\":\"weird\",\"cause\":{\"code\":\"runner_unavailable\"}}", "not json", ""})
    @DisplayName("#555: no cause, a wrong shape or a status other than INFRA_ERROR is never retried")
    void notRetryable(final String json) {
        assertThat(AgentResultStatus.isRetryableInfraError(json)).isFalse();
    }

    @Test
    @DisplayName("#555: the cause code is empty when the result has none")
    void causeCodeEmptyWithoutCause() {
        assertThat(AgentResultStatus.causeCodeOf(null)).isEmpty();
        assertThat(AgentResultStatus.causeCodeOf("{\"status\":\"INFRA_ERROR\"}")).isEmpty();
        assertThat(AgentResultStatus.causeCodeOf("not json")).isEmpty();
    }

    private static String infraError(final String code) {
        return "{\"status\":\"INFRA_ERROR\",\"cause\":{\"code\":\"" + code + "\",\"detail\":\"x\"}}";
    }
}
