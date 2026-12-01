package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Edge cases of the retryable infrastructure causes that {@code AgentResultStatusTest} does not cover: a retryable
 * code under a non-INFRA_ERROR status, malformed cause objects and a numeric code.
 */
class AgentResultStatusBoundaryTest {

    @Nested
    @DisplayName("Retryable infrastructure error causes (#555)")
    class RetryableInfraCauses {

        @Test
        @DisplayName("Retryable cause inside a non-INFRA_ERROR status (e.g. COMPLETED or TIMEOUT) is not retryable")
        void retryableCauseWithNonInfraStatusIgnored() {
            String completed = "{\"status\":\"COMPLETED\",\"cause\":{\"code\":\"runner_unavailable\"}}";
            String timeout = "{\"status\":\"TIMEOUT\",\"cause\":{\"code\":\"wall_clock_exceeded\"}}";

            assertThat(AgentResultStatus.isRetryableInfraError(completed)).isFalse();
            assertThat(AgentResultStatus.isRetryableInfraError(timeout)).isFalse();
        }

        @ParameterizedTest(name = "corrupted cause payload: {0}")
        @ValueSource(strings = {
                "{\"status\":\"INFRA_ERROR\",\"cause\":null}",
                "{\"status\":\"INFRA_ERROR\",\"cause\":\"not an object\"}",
                "{\"status\":\"INFRA_ERROR\",\"cause\":[]}",
                "{\"status\":\"INFRA_ERROR\",\"cause\":{\"code\":null}}",
                "{\"status\":\"INFRA_ERROR\",\"cause\":{\"wrong_field\":\"runner_unavailable\"}}"
        })
        @DisplayName("Malformed or missing cause objects fail gracefully without throwing exceptions")
        void malformedCauseObjectsHandledSafely(final String json) {
            assertThat(AgentResultStatus.isRetryableInfraError(json)).isFalse();
            assertThat(AgentResultStatus.causeCodeOf(json)).isEmpty();
        }

        @Test
        @DisplayName("Numeric cause code is safely read as text representation without matching retryable sets")
        void numericCauseCodeDoesNotMatchRetryable() {
            String json = "{\"status\":\"INFRA_ERROR\",\"cause\":{\"code\":123}}";
            assertThat(AgentResultStatus.causeCodeOf(json)).isEqualTo("123");
            assertThat(AgentResultStatus.isRetryableInfraError(json)).isFalse();
        }
    }
}
