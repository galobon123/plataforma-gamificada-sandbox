package ar.edu.utn.frc.tup.p4.sql.domain;

/**
 * Why a dataset got the verdict it got, in a form a front can turn into its own message. The
 * parameters each reason carries are listed on every constant. A hidden dataset only ever reports
 * {@link #MATCH}, {@link #HIDDEN_DIFFERS} or {@link #HIDDEN_ERROR}, and never any parameter.
 */
@SuppressWarnings("PMD.CommentSize")
public enum SqlFeedbackReason {
    /** The results are equivalent. */
    MATCH,
    /** The results have a different number of rows. Parameters {@code expected_rows} and {@code actual_rows}. */
    ROW_COUNT_DIFFERS,
    /** The results have a different number of columns. Parameters {@code expected} and {@code actual}. */
    COLUMN_COUNT_DIFFERS,
    /** The columns are named differently. Parameters {@code expected_columns} and {@code actual_columns}. */
    COLUMN_NAMES_DIFFER,
    /** The rows are not the same, or there are too many to compare. */
    VALUES_DIFFER,
    /** The rows are the same but not in the order the exercise asks for. Only for ordered exercises. */
    ORDER_DIFFERS,
    /** The last statement did not return rows. */
    NO_RESULT,
    /** The script failed. Parameters {@code code} and {@code params} of the error, see {@link SqlErrorCode}. */
    SCRIPT_ERROR,
    /** The result differs on a hidden dataset. No parameters. */
    HIDDEN_DIFFERS,
    /** The script failed on a hidden dataset. No parameters. */
    HIDDEN_ERROR
}
