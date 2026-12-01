package ar.edu.utn.frc.tup.p4.sqlcontract;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/** Complete filtered runner report; hidden tables never belong to its body.
 * @param schemaVersion report version
 * @param operationId operation correlation
 * @param engineVersion actual engine/policy
 * @param exerciseSnapshot exercise correlation
 * @param responseSnapshot answer correlation
 * @param status terminal execution status
 * @param body purpose-specific result
 */
public record SqlOperationResult(
        @JsonProperty("schema_version") int schemaVersion,
        @JsonProperty("operation_id") UUID operationId,
        @JsonProperty("engine_version") String engineVersion,
        @JsonProperty("exercise_snapshot") String exerciseSnapshot,
        @JsonProperty("response_snapshot") String responseSnapshot,
        @JsonProperty("status") Status status,
        @JsonProperty("body") JsonNode body) {
    /** Execution outcomes, separated from academic score and attempt state. */
    public enum Status {
        /** A complete result for the requested purpose. */
        COMPLETED,
        /** The reference or setup is invalid; never grade a student with it. */
        REFERENCE_INVALID,
        /** Material violates the SQL policy. */
        POLICY_VIOLATION,
        /** A report or work limit was reached without a complete official result. */
        LIMIT_EXCEEDED,
        /** The runner infrastructure did not supply complete evidence. */
        INFRA_ERROR
    }

    /** Checks immutable correlation before any result can be consumed.
     * @param input the admitted request
     * @return whether the report belongs to precisely this work
     */
    public boolean belongsTo(SqlOperationInput input) {
        return schemaVersion == SqlOperationInput.VERSION && input.operationId().equals(operationId)
                && input.engineVersion().equals(engineVersion) && input.exerciseSnapshot().equals(exerciseSnapshot)
                && input.responseSnapshot().equals(responseSnapshot) && status != null && body != null && body.isObject();
    }
}
