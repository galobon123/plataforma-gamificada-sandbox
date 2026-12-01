package ar.edu.utn.frc.tup.p4.sql.domain;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;

/**
 * A result cut to a size that is safe to show: at most 20 rows and 20
 * columns.
 * @param columns the column labels shown
 * @param rows the rows shown, each with one value per column shown
 * @param totalRows how many rows the result has, up to the limit that was read
 * @param truncated whether rows, columns or the result itself were cut
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record SqlPreview(
        @JsonProperty("columns") List<String> columns,
        @JsonProperty("rows") List<List<Object>> rows,
        @JsonProperty("total_rows") int totalRows,
        @JsonProperty("truncated") boolean truncated) {

    /**
     * Most rows shown.
     */
    public static final int MAX_ROWS = 20;

    /**
     * Most columns shown.
     */
    public static final int MAX_COLUMNS = 20;

    /**
     * Creates the preview with immutable copies of its parts.
     * @param columns the column labels
     * @param rows the rows
     * @param totalRows the rows the result has
     * @param truncated whether anything was cut
     */
    public SqlPreview {
        columns = List.copyOf(columns);
        rows = List.copyOf(rows);
    }

    /**
     * Cuts a table to the sizes that are safe to show.
     * @param table the table
     * @return its preview
     */
    public static SqlPreview of(SqlTable table) {
        int columnCount = Math.min(MAX_COLUMNS, table.columns().size());
        List<List<Object>> shown = new ArrayList<>();
        for (List<Object> row : table.rows().subList(0, Math.min(MAX_ROWS, table.rows().size()))) {
            shown.add(new ArrayList<>(row.subList(0, columnCount)));
        }
        boolean cut = table.truncated() || table.rows().size() > MAX_ROWS || table.columns().size() > MAX_COLUMNS;
        return new SqlPreview(table.columns().subList(0, columnCount), shown, table.rows().size(), cut);
    }
}
