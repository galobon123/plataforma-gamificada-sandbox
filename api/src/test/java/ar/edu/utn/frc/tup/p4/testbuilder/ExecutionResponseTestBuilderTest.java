package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.executions.adapter.controller.ExecutionResponse;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class ExecutionResponseTestBuilderTest {

    @Test
    @DisplayName("Default execution response represents completed state with score and tests")
    void defaultExecutionResponseIsCompleted() {
        ExecutionResponse response = ExecutionResponseTestBuilder.anExecutionResponse().build();

        assertThat(response.executionId()).isNotBlank();
        assertThat(response.status()).isEqualTo("COMPLETED");
        assertThat(response.score()).isNotNull();
        assertThat(response.score().earned()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(response.score().max()).isEqualByComparingTo(new BigDecimal("100.00"));
        assertThat(response.suites()).hasSize(1);
        assertThat(response.tests()).hasSize(2);
        assertThat(response.compilation().status()).isEqualTo("OK");
    }

    @Test
    @DisplayName("withCompilation sets the reported compilation status")
    void withCompilationSetsStatus() {
        ExecutionResponse response = ExecutionResponseTestBuilder.anExecutionResponse()
                .withCompilation("FAILED")
                .build();

        assertThat(response.compilation().status()).isEqualTo("FAILED");
    }

    @Test
    @DisplayName("Queued preset strips scores, suites, and tests")
    void queuedPresetStripsDetails() {
        ExecutionResponse response = ExecutionResponseTestBuilder.anExecutionResponse()
                .asQueued()
                .build();

        assertThat(response.status()).isEqualTo("QUEUED");
        assertThat(response.score()).isNull();
        assertThat(response.suites()).isNull();
        assertThat(response.tests()).isNull();
        assertThat(response.compilation()).isNull();
    }
}
