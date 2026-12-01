package ar.edu.utn.frc.tup.p4.sql.domain;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Compares the result of a student with the expected one. Numbers are compared
 * by value ({@code 1.0} equals {@code 1}) within the tolerance of the spec,
 * nulls only equal nulls, and text, dates and booleans must be equal and of the
 * same type: the text {@code '1'} is not the number 1.
 */
@SuppressWarnings("PMD.CommentSize")
public final class SqlResultComparator {

    private SqlResultComparator() {
    }

    /**
     * Outcome of a comparison.
     * @param matches whether the results are equivalent
     * @param reason why they are not, in words; null when they match
     * @param code why they are not, as a code the front can explain
     * @param params the values the code explains itself with
     */
    @SuppressWarnings("PMD.CommentSize")
    public record Comparison(boolean matches, String reason, SqlFeedbackReason code, Map<String, Object> params) {

        /**
         * A comparison that found no difference.
         * @return the matching outcome
         */
        public static Comparison same() {
            return new Comparison(true, null, SqlFeedbackReason.MATCH, Map.of());
        }

        /**
         * A comparison that found a difference.
         * @param reason what differs
         * @param code the same, as a code
         * @param params the values of the code
         * @return the differing outcome
         */
        public static Comparison differs(String reason, SqlFeedbackReason code, Map<String, Object> params) {
            return new Comparison(false, reason, code, params);
        }
    }

    /**
     * Compares two results.
     * @param expected the result of the reference
     * @param actual the result of the student
     * @param spec how to compare
     * @return whether they are equivalent and, if not, the first difference found
     */
    public static Comparison compare(SqlTable expected, SqlTable actual, SqlCompareSpec spec) {
        if (actual.truncated() || expected.truncated()) {
            return Comparison.differs("the result has more rows than can be compared", SqlFeedbackReason.VALUES_DIFFER,
                    Map.of());
        }
        if (expected.columns().size() != actual.columns().size()) {
            return Comparison.differs("the number of columns differs", SqlFeedbackReason.COLUMN_COUNT_DIFFERS,
                    pair("expected", expected.columns().size(), "actual", actual.columns().size()));
        }
        if (spec.columnNames() == SqlCompareSpec.ColumnNames.MATCH && !sameNames(expected, actual)) {
            return Comparison.differs("the column names differ", SqlFeedbackReason.COLUMN_NAMES_DIFFER,
                    pair("expected_columns", expected.columns(), "actual_columns", actual.columns()));
        }
        if (expected.rows().size() != actual.rows().size()) {
            return Comparison.differs("the number of rows differs", SqlFeedbackReason.ROW_COUNT_DIFFERS,
                    pair("expected_rows", expected.rows().size(), "actual_rows", actual.rows().size()));
        }
        if (spec.ordered() ? sameInOrder(expected, actual, spec) : sameAsMultiset(expected, actual, spec)) {
            return Comparison.same();
        }
        // An ordered exercise whose rows are all there, only in another order, is told apart from one whose rows differ.
        if (spec.ordered() && sameAsMultiset(expected, actual, spec)) {
            return Comparison.differs("the rows are the same but not in the expected order",
                    SqlFeedbackReason.ORDER_DIFFERS, Map.of());
        }
        return Comparison.differs("the rows differ", SqlFeedbackReason.VALUES_DIFFER, Map.of());
    }

    // Two parameters in the order they are written, so the JSON always lists them the same way.
    private static Map<String, Object> pair(String first, Object firstValue, String second, Object secondValue) {
        Map<String, Object> params = new LinkedHashMap<>();
        params.put(first, firstValue);
        params.put(second, secondValue);
        return params;
    }

    private static boolean sameNames(SqlTable expected, SqlTable actual) {
        for (int index = 0; index < expected.columns().size(); index++) {
            if (!expected.columns().get(index).equalsIgnoreCase(actual.columns().get(index))) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameInOrder(SqlTable expected, SqlTable actual, SqlCompareSpec spec) {
        for (int index = 0; index < expected.rows().size(); index++) {
            if (!sameRow(expected.rows().get(index), actual.rows().get(index), spec)) {
                return false;
            }
        }
        return true;
    }

    // Every expected row must find its own different actual row, so duplicates count.
    private static boolean sameAsMultiset(SqlTable expected, SqlTable actual, SqlCompareSpec spec) {
        List<List<Object>> pending = new ArrayList<>(actual.rows());
        for (List<Object> row : expected.rows()) {
            int found = indexOfEquivalent(pending, row, spec);
            if (found < 0) {
                return false;
            }
            pending.remove(found);
        }
        return pending.isEmpty();
    }

    private static int indexOfEquivalent(List<List<Object>> candidates, List<Object> row, SqlCompareSpec spec) {
        for (int index = 0; index < candidates.size(); index++) {
            if (sameRow(row, candidates.get(index), spec)) {
                return index;
            }
        }
        return -1;
    }

    private static boolean sameRow(List<Object> expected, List<Object> actual, SqlCompareSpec spec) {
        for (int index = 0; index < expected.size(); index++) {
            if (!sameValue(expected.get(index), actual.get(index), spec.numericTolerance())) {
                return false;
            }
        }
        return true;
    }

    private static boolean sameValue(Object expected, Object actual, BigDecimal tolerance) {
        if (expected instanceof BigDecimal left && actual instanceof BigDecimal right) {
            return left.subtract(right).abs().compareTo(tolerance) <= 0;
        }
        return Objects.equals(expected, actual);
    }
}
