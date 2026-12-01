package ar.edu.utn.frc.tup.p4.sql.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class SqlResultComparatorTest {

    private static final SqlCompareSpec UNORDERED = SqlCompareSpec.defaults();

    private static final SqlCompareSpec ORDERED = new SqlCompareSpec(true, SqlCompareSpec.ColumnNames.MATCH, null);

    private static SqlTable table(List<String> columns, Object[]... rows) {
        List<List<Object>> list = new ArrayList<>();
        for (Object[] row : rows) {
            list.add(Arrays.asList(row));
        }
        return new SqlTable(columns, list, false);
    }

    private static Object[] row(Object... values) {
        return values;
    }

    private static BigDecimal n(String value) {
        return new BigDecimal(value);
    }

    @Test
    void unorderedResultsMatchInAnyOrder() {
        SqlTable expected = table(List.of("a"), row("x"), row("y"));
        SqlTable actual = table(List.of("a"), row("y"), row("x"));

        assertThat(SqlResultComparator.compare(expected, actual, UNORDERED).matches()).isTrue();
        assertThat(SqlResultComparator.compare(expected, actual, ORDERED).matches()).isFalse();
    }

    @Test
    void duplicatesCountOnUnorderedResults() {
        SqlTable expected = table(List.of("a"), row("x"), row("x"), row("y"));
        SqlTable sameCountDifferentMix = table(List.of("a"), row("x"), row("y"), row("y"));

        assertThat(SqlResultComparator.compare(expected, sameCountDifferentMix, UNORDERED).matches()).isFalse();
        assertThat(SqlResultComparator.compare(expected, table(List.of("a"), row("x"), row("y")), UNORDERED)
                .reason()).contains("rows");
    }

    @Test
    void everyDifferenceHasItsCodeAndItsValues() {
        SqlTable expected = table(List.of("a", "b"), row("x", 1), row("y", 2));

        SqlResultComparator.Comparison rows = SqlResultComparator.compare(expected,
                table(List.of("a", "b"), row("x", 1)), UNORDERED);
        SqlResultComparator.Comparison columns = SqlResultComparator.compare(expected,
                table(List.of("a"), row("x"), row("y")), UNORDERED);
        SqlResultComparator.Comparison names = SqlResultComparator.compare(expected,
                table(List.of("a", "c"), row("x", 1), row("y", 2)), UNORDERED);
        SqlResultComparator.Comparison values = SqlResultComparator.compare(expected,
                table(List.of("a", "b"), row("x", 1), row("z", 2)), UNORDERED);

        assertThat(rows.code()).isEqualTo(SqlFeedbackReason.ROW_COUNT_DIFFERS);
        assertThat(rows.params()).isEqualTo(Map.of("expected_rows", 2, "actual_rows", 1));
        assertThat(columns.code()).isEqualTo(SqlFeedbackReason.COLUMN_COUNT_DIFFERS);
        assertThat(columns.params()).isEqualTo(Map.of("expected", 2, "actual", 1));
        assertThat(names.code()).isEqualTo(SqlFeedbackReason.COLUMN_NAMES_DIFFER);
        assertThat(names.params()).isEqualTo(Map.of("expected_columns", List.of("a", "b"),
                "actual_columns", List.of("a", "c")));
        assertThat(values.code()).isEqualTo(SqlFeedbackReason.VALUES_DIFFER);
        assertThat(values.params()).isEmpty();
        assertThat(SqlResultComparator.compare(expected, expected, UNORDERED).code()).isEqualTo(SqlFeedbackReason.MATCH);
    }

    @Test
    void theOrderIsTheReasonOnlyWhenTheExerciseIsOrderedAndTheRowsAreAllThere() {
        SqlTable expected = table(List.of("a"), row("x"), row("y"));
        SqlTable swapped = table(List.of("a"), row("y"), row("x"));
        SqlTable other = table(List.of("a"), row("y"), row("z"));

        assertThat(SqlResultComparator.compare(expected, swapped, ORDERED).code())
                .isEqualTo(SqlFeedbackReason.ORDER_DIFFERS);
        assertThat(SqlResultComparator.compare(expected, other, ORDERED).code())
                .isEqualTo(SqlFeedbackReason.VALUES_DIFFER);
        assertThat(SqlResultComparator.compare(expected, other, UNORDERED).code())
                .isEqualTo(SqlFeedbackReason.VALUES_DIFFER);
        assertThat(SqlResultComparator.compare(expected, swapped, UNORDERED).matches()).isTrue();
    }

    @Test
    void numbersCompareByValueAndWithinTheTolerance() {
        SqlTable expected = table(List.of("v"), row(n("1000.00")));

        assertThat(SqlResultComparator.compare(expected, table(List.of("v"), row(n("1000"))), UNORDERED).matches())
                .isTrue();
        assertThat(SqlResultComparator.compare(expected, table(List.of("v"), row(n("1000.004"))), UNORDERED)
                .matches()).isFalse();
        SqlCompareSpec tolerant = new SqlCompareSpec(false, SqlCompareSpec.ColumnNames.MATCH, n("0.01"));
        assertThat(SqlResultComparator.compare(expected, table(List.of("v"), row(n("1000.004"))), tolerant)
                .matches()).isTrue();
        assertThat(SqlResultComparator.compare(expected, table(List.of("v"), row(n("1000.02"))), tolerant)
                .matches()).isFalse();
    }

    @Test
    void nullsOnlyEqualNullsAndTypesAreNotMixed() {
        assertThat(SqlResultComparator.compare(table(List.of("v"), row((Object) null)),
                table(List.of("v"), row((Object) null)), UNORDERED).matches()).isTrue();
        assertThat(SqlResultComparator.compare(table(List.of("v"), row((Object) null)),
                table(List.of("v"), row("")), UNORDERED).matches()).isFalse();
        assertThat(SqlResultComparator.compare(table(List.of("v"), row((Object) null)),
                table(List.of("v"), row(BigDecimal.ZERO)), UNORDERED).matches()).isFalse();
        assertThat(SqlResultComparator.compare(table(List.of("v"), row(n("1"))),
                table(List.of("v"), row("1")), UNORDERED).matches()).isFalse();
        assertThat(SqlResultComparator.compare(table(List.of("v"), row(Boolean.TRUE)),
                table(List.of("v"), row(n("1"))), UNORDERED).matches()).isFalse();
        assertThat(SqlResultComparator.compare(table(List.of("v"), row("2020-01-15")),
                table(List.of("v"), row("2020-01-15")), UNORDERED).matches()).isTrue();
    }

    @Test
    void textComparisonIsCaseSensitive() {
        assertThat(SqlResultComparator.compare(table(List.of("v"), row("Ana")),
                table(List.of("v"), row("ana")), UNORDERED).matches()).isFalse();
    }

    @Test
    void columnNamesAreComparedUnlessIgnored() {
        SqlTable expected = table(List.of("Name", "Total"), row("a", n("1")));
        SqlTable renamed = table(List.of("name", "cnt"), row("a", n("1")));
        SqlTable sameNamesOtherCase = table(List.of("NAME", "TOTAL"), row("a", n("1")));
        SqlCompareSpec ignore = new SqlCompareSpec(false, SqlCompareSpec.ColumnNames.IGNORE, null);

        assertThat(SqlResultComparator.compare(expected, renamed, UNORDERED).reason()).contains("column names");
        assertThat(SqlResultComparator.compare(expected, renamed, ignore).matches()).isTrue();
        assertThat(SqlResultComparator.compare(expected, sameNamesOtherCase, UNORDERED).matches()).isTrue();
        assertThat(SqlResultComparator.compare(expected, table(List.of("Name"), row("a")), ignore).reason())
                .contains("columns");
    }

    @Test
    void aTruncatedResultNeverMatches() {
        SqlTable cut = new SqlTable(List.of("a"), List.of(List.of("x")), true);

        assertThat(SqlResultComparator.compare(table(List.of("a"), row("x")), cut, UNORDERED).matches()).isFalse();
    }
}
