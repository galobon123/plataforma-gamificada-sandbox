package ar.edu.utn.frc.tup.p4.sqlcontract;

import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Complete dataset identities and privacy checks for official reports. */
final class SqlGradingReportGuard {
    /** Stable feedback field. */
    private static final String PARAMS = "params";
    /** Existing passing verdict. */
    private static final String MATCH = "MATCH";
    /** Existing incorrect verdict. */
    private static final String DIFFERS = "DIFFERS";
    /** Existing script failure verdict. */
    private static final String ERROR = "ERROR";
    /** Closed feedback schema. */
    private static final Set<String> FEEDBACK_FIELDS = Set.of("verdict", SqlReportGuard.MESSAGE,
            "expected", "actual", "reason", PARAMS);

    private SqlGradingReportGuard() {
    }

    static void validate(SqlOperationInput input, JsonNode body) {
        JsonNode datasets = input.material().path("datasets");
        JsonNode items = body.path(SqlReportGuard.ITEMS);
        if (!items.isArray() || datasets.size() == 0 || items.size() != datasets.size()
                || body.hasNonNull(SqlReportGuard.RUN) || body.hasNonNull(SqlReportGuard.TABLES)
                || body.hasNonNull(SqlReportGuard.PROBLEMS)) {
            throw new IllegalArgumentException("SQL grading report is incomplete");
        }
        for (int index = 0; index < items.size(); index++) {
            item(datasets.get(index), items.get(index), index > 0);
        }
    }

    private static void item(JsonNode dataset, JsonNode item, boolean hidden) {
        SqlReportGuard.fields(item, Set.of("dataset_id", "correct", "feedback"));
        if (!dataset.path("id").asText().equals(item.path("dataset_id").asText())
                || !item.path("correct").isBoolean()) {
            throw new IllegalArgumentException("SQL dataset correlation is invalid");
        }
        JsonNode feedback = item.path("feedback");
        SqlReportGuard.fields(feedback, FEEDBACK_FIELDS);
        String verdict = feedback.path("verdict").asText();
        if (!Set.of(MATCH, DIFFERS, ERROR).contains(verdict) || item.path("correct").asBoolean() != MATCH.equals(verdict)) {
            throw new IllegalArgumentException("SQL dataset verdict is invalid");
        }
        if (hidden) {
            hidden(feedback, verdict);
        }
    }

    private static void hidden(JsonNode feedback, String verdict) {
        if (feedback.hasNonNull("expected") || feedback.hasNonNull("actual")
                || feedback.hasNonNull(PARAMS) && (!feedback.path(PARAMS).isObject() || feedback.path(PARAMS).size() != 0)) {
            throw new IllegalArgumentException("SQL report exposes hidden diagnostics");
        }
        String reason = MATCH.equals(verdict) ? MATCH : DIFFERS.equals(verdict) ? "HIDDEN_DIFFERS" : "HIDDEN_ERROR";
        String message = MATCH.equals(verdict) ? "" : DIFFERS.equals(verdict)
                ? "Your result differs on a hidden dataset" : "The script failed on a hidden dataset";
        if (!reason.equals(feedback.path("reason").asText()) || !message.equals(feedback.path(SqlReportGuard.MESSAGE).asText(""))) {
            throw new IllegalArgumentException("SQL report exposes a hidden message or contradicts its verdict");
        }
    }
}
