package ar.edu.utn.frc.tup.p4.sqlcontract;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.ObjectNode;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SqlContractTest {
    private static SqlOperationInput input() {
        return new SqlOperationInput(1, UUID.randomUUID(), SqlOperation.GRADE, "a".repeat(64), "b".repeat(64), "attempt:version",
                SqlOperationInput.ENGINE_VERSION, SqlJson.MAPPER.valueToTree(Map.of("datasets", List.of(
                        Map.of("id", "visible"), Map.of("id", "hidden")))), "SELECT 1", new SqlExecutionLimits(1000, 2000, 3000, 10, 100, 100));
    }

    private static SqlOperationResult result(SqlOperationInput input) {
        return new SqlOperationResult(1, input.operationId(), input.engineVersion(), input.exerciseSnapshot(), input.responseSnapshot(),
                SqlOperationResult.Status.COMPLETED, SqlJson.MAPPER.valueToTree(Map.of("items", List.of(
                        Map.of("dataset_id", "visible", "correct", true, "feedback", Map.of("verdict", "MATCH", "reason", "MATCH", "params", Map.of())),
                        Map.of("dataset_id", "hidden", "correct", true, "feedback", Map.of("verdict", "MATCH", "reason", "MATCH", "params", Map.of()))))));
    }

    @Test
    void everyOwnedRecordMemberHasAnExplicitSnakeCaseWireName() throws Exception {
        for (Class<?> type : List.of(SqlOperationInput.class, SqlOperationResult.class, SqlExecutionLimits.class, SqlCancelVisible.class)) {
            for (var component : type.getRecordComponents()) {
                var property = type.getDeclaredField(component.getName()).getAnnotation(JsonProperty.class);
                assertThat(property).as(type + "." + component.getName()).isNotNull();
                assertThat(property.value()).matches("[a-z][a-z0-9]*(?:_[a-z0-9]+)*");
            }
        }
        var input = input();
        assertThat(SqlJson.MAPPER.readValue(SqlJson.MAPPER.writeValueAsBytes(input), SqlOperationInput.class)).isEqualTo(input);
    }

    @Test
    void noEmptyCorruptMismatchedOrHiddenLeakingReportCanBeAccepted() {
        var input = input();
        var valid = result(input);
        SqlReportGuard.requireValid(input, valid);
        for (String field : List.of("expected", "actual", "params", "message")) {
            ObjectNode body = (ObjectNode) valid.body().deepCopy();
            ObjectNode feedback = (ObjectNode) body.path("items").get(1).path("feedback");
            feedback.put(field, "private-row-data");
            var leaked = new SqlOperationResult(1, input.operationId(), input.engineVersion(), input.exerciseSnapshot(), input.responseSnapshot(),
                    SqlOperationResult.Status.COMPLETED, body);
            assertThatThrownBy(() -> SqlReportGuard.requireValid(input, leaked)).isInstanceOf(IllegalArgumentException.class);
        }
        var empty = new SqlOperationResult(1, input.operationId(), input.engineVersion(), input.exerciseSnapshot(), input.responseSnapshot(),
                SqlOperationResult.Status.COMPLETED, SqlJson.MAPPER.valueToTree(Map.of("items", List.of())));
        assertThatThrownBy(() -> SqlReportGuard.requireValid(input, empty)).isInstanceOf(IllegalArgumentException.class);
        var old = new SqlOperationResult(1, UUID.randomUUID(), input.engineVersion(), input.exerciseSnapshot(), input.responseSnapshot(),
                SqlOperationResult.Status.COMPLETED, valid.body());
        assertThatThrownBy(() -> SqlReportGuard.requireValid(input, old)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void previewCannotCarryAReferenceOrMultipleDatasetsAndUnknownEnginesFailClosed() {
        var input = input();
        assertThatThrownBy(() -> new SqlOperationInput(1, input.operationId(), SqlOperation.PREVIEW, input.exerciseSnapshot(),
                input.responseSnapshot(), input.contextId(), input.engineVersion(), input.material(), "SELECT 1", input.limits()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SqlOperationInput(1, input.operationId(), SqlOperation.GRADE, input.exerciseSnapshot(),
                input.responseSnapshot(), input.contextId(), "unknown-engine", input.material(), "SELECT 1", input.limits()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
