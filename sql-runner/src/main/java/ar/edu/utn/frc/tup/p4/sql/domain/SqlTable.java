package ar.edu.utn.frc.tup.p4.sql.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The rows a query returned, already normalized: every value is null, a
 * {@link java.math.BigDecimal}, a {@link Boolean} or a {@link String}. Dates,
 * times and binary values are text (ISO 8601 and hexadecimal), so two results
 * compare the same way wherever they came from.
 * @param columns the column labels, in order
 * @param rows the rows, each with one value per column
 * @param truncated whether more rows or cells existed than the limits allowed to read
 */
@SuppressWarnings({"PMD.UnusedAssignment", "PMD.CommentSize"})
public record SqlTable(List<String> columns, List<List<Object>> rows, boolean truncated) {

    /**
     * Creates the table with immutable copies of its parts.
     * @param columns the column labels
     * @param rows the rows
     * @param truncated whether the result was cut
     */
    public SqlTable {
        columns = List.copyOf(columns);
        List<List<Object>> copy = new ArrayList<>(rows.size());
        for (List<Object> row : rows) {
            copy.add(Collections.unmodifiableList(new ArrayList<>(row)));
        }
        rows = Collections.unmodifiableList(copy);
    }

    /**
     * Tells whether the table has no rows.
     * @return true when no row was returned
     */
    public boolean isEmpty() {
        return rows.isEmpty();
    }
}
