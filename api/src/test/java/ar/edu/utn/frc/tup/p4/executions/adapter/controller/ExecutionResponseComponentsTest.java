package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import ar.edu.utn.frc.tup.p4.executions.domain.SuiteScore;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue 725 (PR-7c): Multi-component executions expose per-component status, compilation and score.
 */
class ExecutionResponseComponentsTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void completedJobWithV3ComponentsExposesComponentsWithAggregatedScores() {
        final UUID executionId = UUID.randomUUID();
        final String result = """
                {
                  "status": "COMPLETED",
                  "compilation": { "status": "OK" },
                  "components": [
                    { "component_id": "api-a", "status": "COMPLETED", "compilation": { "status": "OK" } },
                    { "component_id": "web-ui", "status": "COMPLETED", "compilation": { "status": "FAILED", "reason": "Syntax error" } }
                  ],
                  "suites": [
                    { "id": "a-basic", "component_id": "api-a", "status": "COMPLETED" },
                    { "id": "a-edge", "component_id": "api-a", "status": "COMPLETED" },
                    { "id": "web-smoke", "component_id": "web-ui", "status": "FAILED" }
                  ],
                  "tests": []
                }
                """;
        final List<SuiteScore> suiteScores = List.of(
                new SuiteScore("a-basic", new BigDecimal("25.00"), new BigDecimal("25.00"), 5, 5),
                new SuiteScore("a-edge", new BigDecimal("15.00"), new BigDecimal("15.00"), 3, 3)
        );
        final GradingJobView view = new GradingJobView(
                executionId, "COMPLETED", result, new BigDecimal("40.00"), new BigDecimal("40.00"),
                null, suiteScores
        );

        final ExecutionResponse response = ExecutionResponse.from(view);

        assertThat(response.components()).isNotNull().hasSize(2);

        final ComponentResponse compA = response.components().get(0);
        assertThat(compA.componentId()).isEqualTo("api-a");
        assertThat(compA.status()).isEqualTo("COMPLETED");
        assertThat(compA.compilation()).isEqualTo(new CompilationResponse("OK", null));
        assertThat(compA.score()).isEqualTo(new ScoreResponse(new BigDecimal("40.00"), new BigDecimal("40.00")));

        final ComponentResponse compWeb = response.components().get(1);
        assertThat(compWeb.componentId()).isEqualTo("web-ui");
        assertThat(compWeb.status()).isEqualTo("COMPLETED");
        assertThat(compWeb.compilation()).isEqualTo(new CompilationResponse("FAILED", "Syntax error"));
        assertThat(compWeb.score()).isNull();
    }

    @Test
    void jobWithoutRootComponentsArrayReturnsNullComponentsAndOmitsFieldInJson() throws JsonProcessingException {
        final UUID executionId = UUID.randomUUID();
        final String result = """
                {
                  "status": "COMPLETED",
                  "compilation": { "status": "OK" },
                  "suites": [
                    { "id": "a-basic", "status": "COMPLETED" }
                  ],
                  "tests": []
                }
                """;
        final List<SuiteScore> suiteScores = List.of(
                new SuiteScore("a-basic", new BigDecimal("50.00"), new BigDecimal("50.00"), 5, 5)
        );
        final GradingJobView view = new GradingJobView(
                executionId, "COMPLETED", result, new BigDecimal("50.00"), new BigDecimal("50.00"),
                null, suiteScores
        );

        final ExecutionResponse response = ExecutionResponse.from(view);

        assertThat(response.components()).isEmpty();

        final JsonNode jsonNode = mapper.valueToTree(response);
        assertThat(jsonNode.has("components")).isFalse();
    }

    @Test
    void nonCompletedJobReturnsNullComponents() {
        final UUID executionId = UUID.randomUUID();
        final String result = """
                {
                  "status": "COMPLETED",
                  "compilation": { "status": "OK" },
                  "components": [
                    { "component_id": "api-a", "status": "COMPLETED", "compilation": { "status": "OK" } }
                  ],
                  "suites": [
                    { "id": "a-basic", "component_id": "api-a", "status": "COMPLETED" }
                  ],
                  "tests": []
                }
                """;
        final GradingJobView view = new GradingJobView(
                executionId, "RUNNING", result, null, null, null, null
        );

        final ExecutionResponse response = ExecutionResponse.from(view);

        assertThat(response.components()).isNull();
    }
}
