package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository.ReceivedJobRow;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlan;
import ar.edu.utn.frc.tup.p4.grading.domain.composition.CompositionPlanSource;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Composition (v2) results through the existing receive flow: v1 is untouched, a v2 result is scored only when a
 * plan exists and the strict check and the readiness gate pass, and {@code grading.yml} alone decides the points.
 * A result that cannot be graded closes the job as {@code INFRA_ERROR} (public {@code INTERNAL_ERROR}, no score):
 * an infrastructure outcome, never a wrong solution, and never an HTTP 400 that leaves the job {@code RUNNING}.
 */
class ReceiveGradingResultCompositionTest {

    private static final long JOB = 11L;
    private static final String RUN = "run-9";
    private static final String CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
            + "\"image\":\"runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa\","
            + "\"suites\":["
            + "{\"id\":\"a-basic\",\"name\":\"A\",\"points\":60,\"select\":{\"classes\":[\"ej4.ABasic\"]},"
            + "\"scoring\":\"proportional\"},"
            + "{\"id\":\"ui-smoke\",\"name\":\"UI\",\"points\":40,\"select\":{\"classes\":[\"ej4.UiSmoke\"]},"
            + "\"scoring\":\"proportional\"}]}";
    private static final CompositionPlan PLAN = CompositionPlan.of(
            List.of("api-a", "api-b", "web-ui"), List.of("api-a", "web-ui"),
            new LinkedHashMap<>(Map.of("a-basic", "api-a", "ui-smoke", "web-ui")));
    private static final ObjectMapper JSON = new ObjectMapper();

    private final GradingJobRepository repository = mock(GradingJobRepository.class);
    private final GradingJobService service = mock(GradingJobService.class);
    private final CompositionPlanSource plans = mock(CompositionPlanSource.class);
    private final ReceivedJobRow row = mock(ReceivedJobRow.class);
    private final ReceiveGradingResult receive =
            new ReceiveGradingResult(repository, service, GradingProfileFixtures.parser(), null, plans);

    private static String suite(final String id, final String clazz, final String state, final String component) {
        final String comp = component == null ? "" : ",\"component_id\":\"" + component + "\"";
        return "{\"id\":\"" + id + "\",\"status\":\"" + state + "\",\"discovered\":["
                + "{\"class_name\":\"" + clazz + "\",\"method_name\":\"a\"},"
                + "{\"class_name\":\"" + clazz + "\",\"method_name\":\"b\"}]" + comp + "}";
    }

    private static String tests(final String id, final String clazz) {
        return "{\"suite\":\"" + id + "\",\"class_name\":\"" + clazz
                + "\",\"method_name\":\"a\",\"tags\":[],\"status\":\"PASSED\"}";
    }

    private static String result(final String version, final String suites) {
        final String prefix = version == null ? "" : "\"schema_version\":" + version + ",";
        return "{" + prefix + "\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"},\"suites\":[" + suites
                + "],\"tests\":[" + tests("a-basic", "ej4.ABasic") + "," + tests("ui-smoke", "ej4.UiSmoke") + "]}";
    }

    private static String bothSuites(final String state, final String compA, final String compB) {
        return suite("a-basic", "ej4.ABasic", state, compA) + "," + suite("ui-smoke", "ej4.UiSmoke", "COMPLETED", compB);
    }

    private void jobIsRunning() {
        when(row.getState()).thenReturn("RUNNING");
        when(row.getClaimedRunId()).thenReturn(RUN);
        when(row.getGradingConfig()).thenReturn(CONFIG);
        when(row.getCreatedAt()).thenReturn(Instant.parse("2026-10-19T10:00:00Z"));
        when(row.getClaimedAt()).thenReturn(Instant.parse("2026-10-19T10:00:05Z"));
        when(repository.findReceivedJob(JOB)).thenReturn(Optional.of(row));
    }

    private void jobHasPlan() {
        jobIsRunning();
        when(plans.planOf(JOB)).thenReturn(Optional.of(PLAN));
    }

    private JsonNode closedAsInfraError() throws Exception {
        final ArgumentCaptor<String> stored = ArgumentCaptor.forClass(String.class);
        verify(service).acceptResult(eq(JOB), eq(RUN), stored.capture(), eq(null), eq(null));
        final JsonNode root = JSON.readTree(stored.getValue());
        assertThat(root.path("status").asText()).isEqualTo("INFRA_ERROR");
        assertThat(root.path("cause").path("code").asText()).isEqualTo("results_invalid");
        assertThat(AgentResultStatus.of(stored.getValue()).name()).isEqualTo("INTERNAL_ERROR");
        return root;
    }

    private void assertClosedAsContractViolation(final String resultJson, final String detail) throws Exception {
        assertThatCode(() -> receive.receive(JOB, RUN, resultJson)).doesNotThrowAnyException();

        assertThat(closedAsInfraError().path("cause").path("detail").asText()).contains(detail);
        verify(service, never()).retryInfraError(any(Long.class), any());
    }

    @Test
    @DisplayName("a v1 result of a job without plan is scored exactly as before")
    void v1ResultWithoutPlanIsUntouched() {
        jobIsRunning();
        when(plans.planOf(JOB)).thenReturn(Optional.empty());
        final String json = result(null, bothSuites("COMPLETED", null, null));

        receive.receive(JOB, RUN, json);

        verify(service).acceptResult(eq(JOB), eq(RUN), eq(json),
                eq(new BigDecimal("50.00")), eq(new BigDecimal("100.00")));
    }

    @Test
    @DisplayName("a v2 result of a job without plan closes as INFRA_ERROR and is never scored as v1")
    void v2ResultWithoutPlanFailsClosed() throws Exception {
        jobIsRunning();
        when(plans.planOf(JOB)).thenReturn(Optional.empty());

        assertClosedAsContractViolation(result("2", bothSuites("COMPLETED", "api-a", "web-ui")),
                "UNSUPPORTED_RESULT_VERSION");
    }

    @Test
    @DisplayName("a matching v2 result is scored by grading.yml points and accepted")
    void matchingV2IsScoredByTheConfigPoints() {
        jobHasPlan();
        final String json = result("2", bothSuites("COMPLETED", "api-a", "web-ui"));

        receive.receive(JOB, RUN, json);

        verify(service).acceptResult(eq(JOB), eq(RUN), eq(json),
                eq(new BigDecimal("50.00")), eq(new BigDecimal("100.00")));
    }

    @Test
    @DisplayName("a plan with a result that is not v2 closes as INFRA_ERROR, never scored as v1")
    void planWithV1ResultIsRejected() throws Exception {
        jobHasPlan();

        assertClosedAsContractViolation(result(null, bothSuites("COMPLETED", null, null)),
                "UNSUPPORTED_RESULT_VERSION");
    }

    @Test
    @DisplayName("a v2 result with a mismatched component closes as INFRA_ERROR")
    void componentMismatchIsRejected() throws Exception {
        jobHasPlan();

        assertClosedAsContractViolation(result("2", bothSuites("COMPLETED", "api-b", "web-ui")),
                "COMPONENT_MISMATCH");
    }

    @Test
    @DisplayName("a v2 result missing a plan suite closes as INFRA_ERROR, not graded partially")
    void missingSuiteIsRejected() throws Exception {
        jobHasPlan();

        assertClosedAsContractViolation(result("2", suite("a-basic", "ej4.ABasic", "COMPLETED", "api-a")),
                "SUITE_MISSING");
    }

    @Test
    @DisplayName("a v2 compilation failure without suites reaches the gate and is graded, not an INFRA_ERROR")
    void compilationFailureWithoutSuitesIsGraded() {
        jobHasPlan();
        final String json = "{\"schema_version\":2,\"status\":\"COMPLETED\","
                + "\"compilation\":{\"status\":\"FAILED\"},\"suites\":[],\"tests\":[]}";

        receive.receive(JOB, RUN, json);

        verify(service).acceptResult(eq(JOB), eq(RUN), eq(json),
                eq(new BigDecimal("0.00")), eq(new BigDecimal("100.00")));
        verify(service, never()).retryInfraError(any(Long.class), any());
    }

    @Test
    @DisplayName("a v2 result with suites missing and a successful compilation is still rejected")
    void emptySuitesWithSuccessfulCompilationIsRejected() throws Exception {
        jobHasPlan();
        final String json = "{\"schema_version\":2,\"status\":\"COMPLETED\","
                + "\"compilation\":{\"status\":\"OK\"},\"suites\":[],\"tests\":[]}";

        assertClosedAsContractViolation(json, "SUITE_MISSING");
    }

    @Test
    @DisplayName("a component not ready on the first delivery is requeued once, like a retryable INFRA_ERROR")
    void notReadyComponentIsRetriedOnce() {
        jobHasPlan();
        when(service.retryInfraError(JOB, RUN)).thenReturn(true);

        assertThatCode(() -> receive.receive(JOB, RUN, result("2", bothSuites("ERROR", "api-a", "web-ui"))))
                .doesNotThrowAnyException();

        verify(service).retryInfraError(JOB, RUN);
        verify(service, never()).acceptResult(any(Long.class), any(), any(), any(), any());
    }

    @Test
    @DisplayName("a component still not ready after the retry closes the job as INFRA_ERROR naming that component")
    void notReadyComponentAfterTheRetryIsAnInfraError() throws Exception {
        jobHasPlan();
        when(row.getInfraRetryCount()).thenReturn(1);

        receive.receive(JOB, RUN, result("2", bothSuites("ERROR", "api-a", "web-ui")));

        verify(service, never()).retryInfraError(any(Long.class), any());
        assertThat(closedAsInfraError().path("cause").path("detail").asText())
                .contains("api-a").contains("SUITE_ERRORED").doesNotContain("web-ui");
    }

    @Test
    @DisplayName("a plan whose suites differ from grading.yml closes as INFRA_ERROR: the config is the only owner")
    void planNotMatchingTheConfigIsRejected() throws Exception {
        jobIsRunning();
        when(plans.planOf(JOB)).thenReturn(Optional.of(CompositionPlan.of(
                List.of("api-a"), List.of("api-a"), Map.of("a-basic", "api-a"))));

        assertClosedAsContractViolation(result("2", suite("a-basic", "ej4.ABasic", "COMPLETED", "api-a")),
                "SUITES_DO_NOT_MATCH_CONFIG");
    }

    @Test
    @DisplayName("a broken persisted composition closes as INFRA_ERROR naming the violation, never scored as v1")
    void brokenPersistedCompositionIsAContractViolation() throws Exception {
        jobIsRunning();
        when(plans.planOf(JOB)).thenThrow(new ar.edu.utn.frc.tup.p4.grading.domain.composition
                .InvalidCompositionPlanException(ar.edu.utn.frc.tup.p4.grading.domain.composition
                        .PlanViolation.COMPOSITION_INCOMPLETE));

        assertClosedAsContractViolation(result(null, bothSuites("COMPLETED", null, null)), "COMPOSITION_INCOMPLETE");
    }

    @Test
    @DisplayName("a wrong solution of a ready composition is a scored COMPLETED, never an INFRA_ERROR")
    void wrongSolutionIsScoredNotInfra() {
        jobHasPlan();
        final String json = "{\"schema_version\":2,\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"},"
                + "\"suites\":[" + bothSuites("COMPLETED", "api-a", "web-ui") + "],\"tests\":[]}";

        receive.receive(JOB, RUN, json);

        verify(service).acceptResult(eq(JOB), eq(RUN), eq(json),
                eq(new BigDecimal("0.00")), eq(new BigDecimal("100.00")));
    }

    @Test
    @DisplayName("a v2 TIMEOUT or OOM of a composition is the student's outcome: scored, missing tests NOT_RUN")
    void timeoutOfACompositionIsScoredNotInfra() {
        jobHasPlan();
        final String timeout = "{\"schema_version\":2,\"status\":\"TIMEOUT\"}";
        final String oom = "{\"schema_version\":2,\"status\":\"OOM\"}";

        receive.receive(JOB, RUN, timeout);
        receive.receive(JOB, RUN, oom);

        verify(service).acceptResult(eq(JOB), eq(RUN), eq(timeout),
                eq(new BigDecimal("0.00")), eq(new BigDecimal("100.00")));
        verify(service).acceptResult(eq(JOB), eq(RUN), eq(oom),
                eq(new BigDecimal("0.00")), eq(new BigDecimal("100.00")));
        verify(service, never()).retryInfraError(any(Long.class), any());
    }

    @Test
    @DisplayName("a TIMEOUT of a composition without schema_version 2 or 3 closes as INFRA_ERROR, never scored as v1")
    void unversionedTimeoutOfACompositionIsRejected() throws Exception {
        jobHasPlan();

        assertClosedAsContractViolation("{\"status\":\"TIMEOUT\"}", "UNSUPPORTED_RESULT_VERSION");
    }

    @Test
    @DisplayName("a v3 result with one component failed and one OK is scored only for the compiled component and completed")
    void v3ResultWithPartiallyFailedComponentsIsScoredAndCompleted() {
        jobHasPlan();
        // PLAN has a-basic (60 pts in api-a) and ui-smoke (40 pts in web-ui).
        // In this v3 result, api-a compilation failed and web-ui compilation succeeded.
        // web-ui reports ui-smoke with 1 passed test out of 2 discovered -> proportional score gives 20.00 out of 100.00.
        final String v3Json = """
                {
                  "schema_version": 3,
                  "status": "COMPLETED",
                  "compilation": {"status": "OK"},
                  "components": [
                    {"component_id": "api-a", "status": "COMPLETED", "compilation": {"status": "FAILED", "reason": "Compilation error"}},
                    {"component_id": "web-ui", "status": "COMPLETED", "compilation": {"status": "OK"}}
                  ],
                  "suites": [
                    {
                      "id": "ui-smoke",
                      "component_id": "web-ui",
                      "status": "COMPLETED",
                      "discovered": [
                        {"class_name": "ej4.UiSmoke", "method_name": "a"},
                        {"class_name": "ej4.UiSmoke", "method_name": "b"}
                      ]
                    }
                  ],
                  "tests": [
                    {"suite": "ui-smoke", "class_name": "ej4.UiSmoke", "method_name": "a", "tags": [], "status": "PASSED"}
                  ]
                }
                """;

        receive.receive(JOB, RUN, v3Json);

        verify(service).acceptResult(eq(JOB), eq(RUN), eq(v3Json),
                eq(new BigDecimal("20.00")), eq(new BigDecimal("100.00")));
    }

    @Test
    @DisplayName("an unscored status keeps its v1 path even for a job with plan")
    void unscoredStatusIsNotCheckedAgainstThePlan() {
        jobHasPlan();
        final String json = "{\"status\":\"INTERNAL_ERROR\"}";

        assertThatCode(() -> receive.receive(JOB, RUN, json)).doesNotThrowAnyException();

        verify(service).acceptResult(eq(JOB), eq(RUN), eq(json), eq(null), eq(null));
    }
}
