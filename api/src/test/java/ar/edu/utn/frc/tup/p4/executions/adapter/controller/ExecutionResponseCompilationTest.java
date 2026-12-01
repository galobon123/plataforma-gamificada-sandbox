package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionDetail;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issues 283 y 386: ExecutionResponse.from(GradingJobView) publica compilation.status solo con
 * evidencia (OK o FAILED literal en el resultado aceptado) y compilation.reason cuando FAILED.
 */
class ExecutionResponseCompilationTest {

    private static ExecutionResponse completed(final String result) {
        return ExecutionResponse.from(new GradingJobView(UUID.randomUUID(), "COMPLETED", result,
                BigDecimal.ZERO, BigDecimal.TEN));
    }

    @Test
    void failedIsPublishedEvenWithEmptySuitesAndTests() {
        final ExecutionResponse response = completed(
                "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"FAILED\"},\"suites\":[],\"tests\":[]}");

        assertThat(response.compilation()).isEqualTo(new CompilationResponse("FAILED", null));
        assertThat(response.suites()).isEmpty();
        assertThat(response.tests()).isEmpty();
    }

    @Test
    void failedWithReasonIsPublished() {
        final ExecutionResponse responseProjectTooLarge = completed(
                "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"FAILED\",\"reason\":\"project_too_large\"},\"suites\":[],\"tests\":[]}");
        assertThat(responseProjectTooLarge.compilation()).isEqualTo(new CompilationResponse("FAILED", "project_too_large"));

        final ExecutionResponse responseTimedOut = completed(
                "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"FAILED\",\"reason\":\"timed_out\"},\"suites\":[],\"tests\":[]}");
        assertThat(responseTimedOut.compilation()).isEqualTo(new CompilationResponse("FAILED", "timed_out"));

        final ExecutionResponse responseRejected = completed(
                "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"FAILED\",\"reason\":\"rejected\"},\"suites\":[],\"tests\":[]}");
        assertThat(responseRejected.compilation()).isEqualTo(new CompilationResponse("FAILED", "rejected"));
    }

    @Test
    void okIsPublishedEvenWithEmptySuitesAndTests() {
        final ExecutionResponse response = completed(
                "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"},\"suites\":[],\"tests\":[]}");

        assertThat(response.compilation()).isEqualTo(new CompilationResponse("OK", null));
    }

    @Test
    void okIgnoresReason() {
        final ExecutionResponse response = completed(
                "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\",\"reason\":\"something\"},\"suites\":[],\"tests\":[]}");

        assertThat(response.compilation()).isEqualTo(new CompilationResponse("OK", null));
    }

    @Test
    void okIsPublishedAlongsideSuitesAndTests() {
        final ExecutionResponse response = completed("""
                {"status":"COMPLETED","compilation":{"status":"OK","messages":["secreto"]},
                 "suites":[{"id":"a","status":"COMPLETED"}],
                 "tests":[{"suite":"a","class_name":"C","method_name":"m","tags":[],"status":"PASSED"}]}""");

        assertThat(response.compilation()).isEqualTo(new CompilationResponse("OK", null));
        assertThat(response.suites()).hasSize(1);
        assertThat(response.tests()).hasSize(1);
    }

    @Test
    void emptyListsNeverInferFailed() {
        assertThat(completed("{\"status\":\"COMPLETED\",\"suites\":[],\"tests\":[]}").compilation()).isNull();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {
        "{\"status\":\"COMPLETED\"}",
        "{\"status\":\"COMPLETED\",\"compilation\":null}",
        "{\"status\":\"COMPLETED\",\"compilation\":{}}",
        "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":null}}",
        "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"WEIRD\"}}",
        "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"ok\"}}",
        "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":1}}",
        "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":true}}",
        "{\"status\":\"COMPLETED\",\"compilation\":\"OK\"}",
        "not json"})
    void withoutValidEvidenceTheFieldIsOmitted(final String result) {
        assertThat(completed(result).compilation()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"TIMEOUT", "OOM", "INFRA_ERROR"})
    void nonGradedAgentStatusesOmitCompilation(final String agentStatus) {
        final ExecutionResponse response = completed(
                "{\"status\":\"" + agentStatus + "\",\"compilation\":{\"status\":\"FAILED\"}}");

        assertThat(response.compilation()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"PENDING", "DISPATCHED", "RUNNING", "INFRA_FAILED", "TIMED_OUT"})
    void nonTerminalAndInfraStatesOmitCompilation(final String state) {
        final ExecutionResponse response = ExecutionResponse.from(
                new GradingJobView(UUID.randomUUID(), state, null, null, null));

        assertThat(response.compilation()).isNull();
    }

    @Test
    void historicalResponsesHaveNoCompilation() {
        assertThat(new ExecutionResponse("e1", "QUEUED", null).compilation()).isNull();
    }
}
