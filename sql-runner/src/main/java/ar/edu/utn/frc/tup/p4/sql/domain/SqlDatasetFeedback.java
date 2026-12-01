package ar.edu.utn.frc.tup.p4.sql.domain;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * What the student is told about one dataset. For a hidden dataset it never
 * carries data: only whether the result matched, differed or failed.
 * @param verdict how the result compared
 * @param message an explanation for the student, in English
 * @param expected the expected result, only for the visible dataset when the results differ
 * @param actual the result of the student, only for the visible dataset when the results differ
 * @param reason why the dataset got its verdict, for the front to explain in its own words
 * @param params the values the reason explains itself with, empty when it has none
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@SuppressWarnings({"PMD.CommentSize", "PMD.UnusedAssignment"})
public record SqlDatasetFeedback(
        @JsonProperty("verdict") Verdict verdict,
        @JsonProperty("message") String message,
        @JsonProperty("expected") SqlPreview expected,
        @JsonProperty("actual") SqlPreview actual,
        @JsonProperty("reason") SqlFeedbackReason reason,
        @JsonProperty("params") Map<String, Object> params) {

    /**
     * How the result of the student compared with the expected one.
     */
    public enum Verdict {
        /** The results are equivalent. */
        MATCH,
        /** The results differ. */
        DIFFERS,
        /** The script did not produce a result. */
        ERROR
    }

    /**
     * Creates the feedback with its own copy of the parameters. A feedback read back without a reason
     * (stored before the reason existed) gets the one its verdict implies.
     * @param verdict how the result compared
     * @param message an explanation for the student
     * @param expected the expected result, if shown
     * @param actual the result of the student, if shown
     * @param reason why the dataset got its verdict, may be null
     * @param params the values of the reason, may be null
     */
    public SqlDatasetFeedback {
        if (reason == null) {
            reason = switch (verdict) {
                case MATCH -> SqlFeedbackReason.MATCH;
                case DIFFERS -> SqlFeedbackReason.VALUES_DIFFER;
                case ERROR -> SqlFeedbackReason.SCRIPT_ERROR;
            };
        }
        params = params == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(params));
    }

    /**
     * Feedback for a result that matched.
     * @return the feedback
     */
    public static SqlDatasetFeedback match() {
        return new SqlDatasetFeedback(Verdict.MATCH, null, null, null, SqlFeedbackReason.MATCH, null);
    }

    /**
     * Feedback for a script that failed on the visible dataset.
     * @param message what went wrong, safe to show
     * @param error the failure as code and parameters
     * @return the feedback
     */
    public static SqlDatasetFeedback scriptError(String message, SqlError error) {
        SqlFeedbackReason reason = error.code() == SqlErrorCode.NO_RESULT
                ? SqlFeedbackReason.NO_RESULT : SqlFeedbackReason.SCRIPT_ERROR;
        Map<String, Object> params = new LinkedHashMap<>();
        if (reason == SqlFeedbackReason.SCRIPT_ERROR) {
            params.put("code", error.code().name());
            params.put("params", error.params());
        }
        return new SqlDatasetFeedback(Verdict.ERROR, message, null, null, reason, params);
    }

    /**
     * Feedback for a script that failed on a hidden dataset: it says nothing about why.
     * @param message the fixed message
     * @return the feedback
     */
    public static SqlDatasetFeedback hiddenError(String message) {
        return new SqlDatasetFeedback(Verdict.ERROR, message, null, null, SqlFeedbackReason.HIDDEN_ERROR, null);
    }

    /**
     * Feedback for a result that differs on a hidden dataset: no data and no counts.
     * @param message the fixed message
     * @return the feedback
     */
    public static SqlDatasetFeedback hiddenDiffers(String message) {
        return new SqlDatasetFeedback(Verdict.DIFFERS, message, null, null, SqlFeedbackReason.HIDDEN_DIFFERS, null);
    }

    /**
     * Feedback for a result that differs on the visible dataset.
     * @param message the explanation
     * @param comparison what the comparison found
     * @param expected the expected result
     * @param actual the result of the student
     * @return the feedback with both results
     */
    public static SqlDatasetFeedback differs(String message, SqlResultComparator.Comparison comparison,
            SqlTable expected, SqlTable actual) {
        return new SqlDatasetFeedback(Verdict.DIFFERS, message, SqlPreview.of(expected), SqlPreview.of(actual),
                comparison.code(), comparison.params());
    }
}
