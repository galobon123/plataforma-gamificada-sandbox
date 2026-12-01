package ar.edu.utn.frc.tup.p4.sql.domain;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;

/**
 * How the result of the student is compared with the reference.
 * @param ordered whether the order of the rows matters
 * @param columnNames whether the column labels must match
 * @param numericTolerance largest difference between two numbers that still counts as equal
 */
@SuppressWarnings({"PMD.UnusedAssignment", "PMD.CommentSize"})
public record SqlCompareSpec(
        @JsonProperty("ordered") boolean ordered,
        @JsonProperty("column_names") ColumnNames columnNames,
        @JsonProperty("numeric_tolerance") BigDecimal numericTolerance) {

    /**
     * Whether the column labels take part in the comparison.
     */
    public enum ColumnNames {
        /** The labels must be equal, ignoring case. */
        MATCH,
        /** Only the values count. */
        IGNORE
    }

    /**
     * Creates the spec with its defaults: unordered, matching names, no tolerance.
     * @param ordered whether the order of the rows matters
     * @param columnNames whether the column labels must match, MATCH when null
     * @param numericTolerance the tolerance, zero when null
     */
    public SqlCompareSpec {
        columnNames = columnNames == null ? ColumnNames.MATCH : columnNames;
        numericTolerance = numericTolerance == null ? BigDecimal.ZERO : numericTolerance;
    }

    /**
     * The spec used when the key declares none.
     * @return unordered rows, matching column names and exact numbers
     */
    public static SqlCompareSpec defaults() {
        return new SqlCompareSpec(false, ColumnNames.MATCH, BigDecimal.ZERO);
    }
}
