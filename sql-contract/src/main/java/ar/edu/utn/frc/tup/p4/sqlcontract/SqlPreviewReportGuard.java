package ar.edu.utn.frc.tup.p4.sqlcontract;

import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Visible catalog/trial reports cannot carry official dataset evidence. */
final class SqlPreviewReportGuard {
    /** Existing success status. */
    private static final String OK = "OK";

    private SqlPreviewReportGuard() {
    }

    static void validate(SqlOperationInput input, JsonNode body) {
        if (body.hasNonNull(SqlReportGuard.ITEMS) || body.hasNonNull(SqlReportGuard.PROBLEMS)) {
            throw new IllegalArgumentException("SQL preview contains privileged evidence");
        }
        if (input.answer() == null) {
            if (!body.path(SqlReportGuard.TABLES).isArray() || body.hasNonNull(SqlReportGuard.RUN)) {
                throw new IllegalArgumentException("SQL catalog is incomplete");
            }
            return;
        }
        JsonNode run = body.path(SqlReportGuard.RUN);
        SqlReportGuard.fields(run, Set.of("status", "columns", "rows", "row_count", "truncated", "duration_ms", "error"));
        if (body.hasNonNull(SqlReportGuard.TABLES) || !Set.of(OK, "ERROR").contains(run.path("status").asText())) {
            throw new IllegalArgumentException("SQL preview is incomplete");
        }
        if (OK.equals(run.path("status").asText())) {
            table(input, run);
        } else if (!run.path("error").isObject()) {
            throw new IllegalArgumentException("SQL error evidence is missing");
        }
    }

    private static void table(SqlOperationInput input, JsonNode run) {
        JsonNode columns = run.path("columns");
        JsonNode rows = run.path("rows");
        if (!columns.isArray() || !rows.isArray() || rows.size() > input.limits().maxRows()
                || run.path("row_count").asInt(-1) != rows.size() || !run.path("truncated").isBoolean()) {
            throw new IllegalArgumentException("SQL visible table is incomplete");
        }
        for (JsonNode row : rows) {
            if (!row.isArray() || row.size() != columns.size()) {
                throw new IllegalArgumentException("SQL visible row is incomplete");
            }
        }
    }
}
