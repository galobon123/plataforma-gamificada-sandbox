package ar.edu.utn.frc.tup.p4.sqlcontract;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Bounded work, independent of container resource backstops.
 * @param statementTimeoutMs maximum time of one fresh-database execution
 * @param datasetTimeoutMs maximum reference plus answer time per dataset
 * @param workTimeoutMs maximum work time
 * @param maxRows maximum captured rows
 * @param maxCells maximum captured cells
 * @param maxValueChars maximum characters of one captured value
 */
public record SqlExecutionLimits(
        @JsonProperty("statement_timeout_ms") long statementTimeoutMs,
        @JsonProperty("dataset_timeout_ms") long datasetTimeoutMs,
        @JsonProperty("work_timeout_ms") long workTimeoutMs,
        @JsonProperty("max_rows") int maxRows,
        @JsonProperty("max_cells") int maxCells,
        @JsonProperty("max_value_chars") int maxValueChars) {
    /** Absolute work cap; the container is killed independently. */
    public static final long MAX_WORK_MS = 30_000;
    /** Absolute number of returned cells. */
    public static final int MAX_CELLS = 20_000;
    /** Validates limits before any execution is admitted. */
    public SqlExecutionLimits {
        if (statementTimeoutMs < 1 || statementTimeoutMs > MAX_WORK_MS
                || datasetTimeoutMs < statementTimeoutMs || datasetTimeoutMs > MAX_WORK_MS
                || workTimeoutMs < 1 || workTimeoutMs > MAX_WORK_MS
                || maxRows < 1 || maxRows > MAX_CELLS || maxCells < 1 || maxCells > MAX_CELLS
                || maxValueChars < 1 || maxValueChars > MAX_CELLS) {
            throw new IllegalArgumentException("SQL limits exceed the versioned runner policy");
        }
    }
}
