package ar.edu.utn.frc.tup.p4.sqlcontract;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.Objects;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Immutable SQL work, supplied only by the authoritative Practical service.
 * @param schemaVersion contract version
 * @param operationId correlation and idempotency identity
 * @param operation authorized purpose
 * @param exerciseSnapshot digest of the authoritative exercise material
 * @param responseSnapshot digest of the answer, or of the catalog-read sentinel
 * @param contextId attempt/version identity; a teacher certification can use the exercise digest
 * @param engineVersion pinned engine and policy identity
 * @param material SQL key; PREVIEW must have one dataset and no reference
 * @param answer frozen answer, null only for certification or visible catalog reads
 * @param limits execution limits
 */
public record SqlOperationInput(
        @JsonProperty("schema_version") int schemaVersion,
        @JsonProperty("operation_id") UUID operationId,
        @JsonProperty("operation") SqlOperation operation,
        @JsonProperty("exercise_snapshot") String exerciseSnapshot,
        @JsonProperty("response_snapshot") String responseSnapshot,
        @JsonProperty("context_id") String contextId,
        @JsonProperty("engine_version") String engineVersion,
        @JsonProperty("material") JsonNode material,
        @JsonProperty("answer") String answer,
        @JsonProperty("limits") SqlExecutionLimits limits) {
    /** Engine and semantic policy, deliberately independent of application persistence. */
    public static final String ENGINE_VERSION = "h2-2.4.240-mssql-v1";
    /** Only the first contract is currently supported. */
    public static final int VERSION = 1;
    /** Existing maximum answer size, in characters. */
    public static final int MAX_ANSWER_CHARS = 20_000;
    /** Rejects missing identities, unbounded material and privileged preview requests. */
    public SqlOperationInput {
        Objects.requireNonNull(operationId, "operation_id");
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(limits, "limits");
        if (schemaVersion != VERSION || !ENGINE_VERSION.equals(engineVersion)
                || exerciseSnapshot == null || !exerciseSnapshot.matches("[0-9a-f]{64}")
                || responseSnapshot == null || !responseSnapshot.matches("[0-9a-f]{64}")
                || contextId == null || contextId.isBlank() || contextId.length() > SqlJson.MAX_CONTEXT_CHARS
                || material == null || !material.isObject() || answer != null && answer.length() > MAX_ANSWER_CHARS) {
            throw new IllegalArgumentException("SQL operation identity or material is invalid");
        }
        if (operation == SqlOperation.PREVIEW && (!material.path("datasets").isArray()
                || material.path("datasets").size() != 1
                || material.hasNonNull("reference"))) {
            throw new IllegalArgumentException("SQL preview accepts only visible material and no reference");
        }
        if (operation == SqlOperation.GRADE && answer == null) {
            throw new IllegalArgumentException("SQL grading requires a frozen answer");
        }
    }
}
