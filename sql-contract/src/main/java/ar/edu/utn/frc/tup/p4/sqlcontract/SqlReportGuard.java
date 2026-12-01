package ar.edu.utn.frc.tup.p4.sqlcontract;

import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Correlation, completeness and privacy checks before a report crosses a service boundary. */
public final class SqlReportGuard {
    /** Purpose-specific body field. */
    static final String ITEMS = "items";
    /** Purpose-specific body field. */
    static final String RUN = "run";
    /** Purpose-specific body field. */
    static final String TABLES = "tables";
    /** Purpose-specific body field. */
    static final String PROBLEMS = "problems";
    /** Diagnostic field. */
    static final String MESSAGE = "message";
    /** Closed body schema. */
    private static final Set<String> BODY_FIELDS = Set.of(PROBLEMS, RUN, TABLES, ITEMS, MESSAGE);

    private SqlReportGuard() {
    }

    /** Validates evidence before storage or academic consumption.
     * @param input admitted material
     * @param result runner report
     */
    public static void requireValid(SqlOperationInput input, SqlOperationResult result) {
        if (result == null || !result.belongsTo(input)
                || SqlJson.MAPPER.writeValueAsBytes(result).length > SqlJson.MAX_REPORT_BYTES) {
            throw new IllegalArgumentException("SQL report correlation or size is invalid");
        }
        JsonNode body = result.body();
        fields(body, BODY_FIELDS);
        if (result.status() != SqlOperationResult.Status.COMPLETED) {
            if (body.hasNonNull(ITEMS) || body.hasNonNull(RUN) || body.hasNonNull(TABLES)) {
                throw new IllegalArgumentException("incomplete SQL work cannot carry academic evidence");
            }
            return;
        }
        if (body.hasNonNull(MESSAGE)) {
            throw new IllegalArgumentException("complete SQL evidence cannot include untyped diagnostics");
        }
        switch (input.operation()) {
            case CERTIFY -> certification(body);
            case PREVIEW -> SqlPreviewReportGuard.validate(input, body);
            case GRADE -> SqlGradingReportGuard.validate(input, body);
            default -> throw new IllegalArgumentException("unknown SQL report purpose");
        }
    }

    private static void certification(JsonNode body) {
        if (!body.path(PROBLEMS).isArray() || body.path(PROBLEMS).size() != 0
                || body.hasNonNull(ITEMS) || body.hasNonNull(RUN) || body.hasNonNull(TABLES)) {
            throw new IllegalArgumentException("SQL certification is incomplete");
        }
    }

    static void fields(JsonNode object, Set<String> allowed) {
        if (!object.isObject()) {
            throw new IllegalArgumentException("SQL report object is missing");
        }
        object.propertyNames().forEach(name -> {
            if (!allowed.contains(name)) {
                throw new IllegalArgumentException("SQL report has an unexpected field");
            }
        });
    }
}
