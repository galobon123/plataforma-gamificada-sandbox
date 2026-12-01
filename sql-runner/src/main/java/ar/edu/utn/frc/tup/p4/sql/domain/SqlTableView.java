package ar.edu.utn.frc.tup.p4.sql.domain;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * A table of the exercise as the student sees it: its columns and the rows of the visible dataset.
 * @param name the table name, as the professor wrote it
 * @param columns the columns, in the order of the table
 * @param rows the first rows of the table, in the order of its columns
 * @param rowCount how many rows the table has
 * @param truncated whether the table has more rows than are returned
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.UnusedAssignment"})
public record SqlTableView(
        @JsonProperty("name") String name,
        @JsonProperty("columns") List<Column> columns,
        @JsonProperty("rows") List<List<Object>> rows,
        @JsonProperty("row_count") int rowCount,
        @JsonProperty("truncated") boolean truncated) {

    /**
     * Creates the table with immutable copies of its lists.
     * @param name the table name
     * @param columns the columns
     * @param rows the rows
     * @param rowCount how many rows the table has
     * @param truncated whether there are more rows than returned
     */
    public SqlTableView {
        columns = List.copyOf(columns);
        rows = List.copyOf(rows);
    }

    /**
     * A column of a table.
     * @param name the column name
     * @param type the type as the professor wrote it, such as {@code NVARCHAR(50)}
     * @param primaryKey whether the column is part of the primary key
     * @param nullable whether the column accepts {@code NULL}
     * @param references the column this one points to, null when it is not a foreign key
     */
    public record Column(
            @JsonProperty("name") String name,
            @JsonProperty("type") String type,
            @JsonProperty("primary_key") boolean primaryKey,
            @JsonProperty("nullable") boolean nullable,
            @JsonProperty("references") Reference references) {
    }

    /**
     * The column a foreign key points to.
     * @param table the table
     * @param column the column
     */
    public record Reference(
            @JsonProperty("table") String table,
            @JsonProperty("column") String column) {
    }
}
