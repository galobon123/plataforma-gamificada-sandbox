package ar.edu.utn.frc.tup.p4.sql.engine;

import ar.edu.utn.frc.tup.p4.sql.domain.SqlScript;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlSchemaTypes;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlTableView;


import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Describes the tables an exercise starts with by building them in a fresh database and reading the
 * catalog of the engine: which tables and columns exist, which columns are keys, which accept NULL,
 * which point to another table, and the first rows of each. Nothing is read from the text of the
 * schema except the label of each type and the order of the tables (see {@link SqlSchemaTypes}).
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidInstantiatingObjectsInLoops", "PMD.GodClass"})
public class SqlCatalogReader {

    /**
     * Most rows returned of each table.
     */
    public static final int MAX_ROWS_PER_TABLE = 50;

    /** Maximum catalog column allocation. */
    private static final int MAX_COLUMNS = 512;

    /**
     * Separates the parts of a key made of several names.
     */
    private static final String SEPARATOR = "|";

    /**
     * Engine that builds the database.
     */
    private final H2SqlEngine engine;

    /**
     * Settings.
     */
    private final SqlProperties properties;

    /**
     * Creates the reader.
     * @param sqlEngine the engine that builds the database under the execution limits
     * @param settings the limits
     */
    public SqlCatalogReader(H2SqlEngine sqlEngine, SqlProperties settings) {
        this.engine = sqlEngine;
        this.properties = settings;
    }

    // A column as the catalog describes it, before the keys are known.
    private record ColumnInfo(String name, boolean nullable, String engineType) {
    }

    /**
     * Builds the tables of an exercise and describes them.
     * @param setup the schema and the data to build
     * @param declared the types and the order of the tables as the professor wrote them
     * @return the tables, in the order they were declared
     * @throws SqlGuardException when the guard refused or stopped the work
     * @throws IllegalStateException when the setup or the reading failed
     */
    public List<SqlTableView> read(List<SqlScript> setup, SqlSchemaTypes declared) {
        return engine.inDatabase(setup, admin -> describe(admin, declared));
    }

    private List<SqlTableView> describe(Connection admin, SqlSchemaTypes declared) throws SQLException {
        try (Statement statement = admin.createStatement()) {
            Map<String, List<ColumnInfo>> columns = columnsOf(statement);
            Set<String> primaryKeys = primaryKeysOf(statement);
            Map<String, SqlTableView.Reference> references = referencesOf(statement);
            List<SqlTableView> tables = new ArrayList<>();
            for (String table : orderOf(columns.keySet(), declared)) {
                tables.add(describeTable(statement, table, columns.get(table), primaryKeys, references, declared));
            }
            return tables;
        }
    }

    // Declared tables first, in the order of the script; any other table by name.
    private static List<String> orderOf(Set<String> existing, SqlSchemaTypes declared) {
        List<String> ordered = new ArrayList<>();
        for (String name : declared.tableOrder()) {
            existing.stream().filter(table -> table.equalsIgnoreCase(name)).findFirst().ifPresent(ordered::add);
        }
        existing.stream().filter(table -> !ordered.contains(table))
                .sorted(Comparator.comparing((String table) -> table.toLowerCase(Locale.ROOT)))
                .forEach(ordered::add);
        return ordered;
    }

    private Map<String, List<ColumnInfo>> columnsOf(Statement statement) throws SQLException {
        Map<String, List<ColumnInfo>> columns = new LinkedHashMap<>();
        try (ResultSet rows = statement.executeQuery(
                "SELECT t.TABLE_NAME, c.COLUMN_NAME, c.IS_NULLABLE, c.DATA_TYPE, c.CHARACTER_MAXIMUM_LENGTH,"
                        + " c.NUMERIC_PRECISION, c.NUMERIC_SCALE FROM INFORMATION_SCHEMA.TABLES t"
                        + " JOIN INFORMATION_SCHEMA.COLUMNS c ON c.TABLE_SCHEMA = t.TABLE_SCHEMA"
                        + " AND c.TABLE_NAME = t.TABLE_NAME WHERE t.TABLE_SCHEMA = 'DBO'"
                        + " AND t.TABLE_TYPE = 'BASE TABLE' ORDER BY t.TABLE_NAME, c.ORDINAL_POSITION")) {
            while (rows.next()) {
                columns.computeIfAbsent(rows.getString("TABLE_NAME"), table -> new ArrayList<>()).add(new ColumnInfo(
                        rows.getString("COLUMN_NAME"), "YES".equals(rows.getString("IS_NULLABLE")), engineType(rows)));
            }
        }
        return columns;
    }

    // The type as the engine names it, only for a column the schema script does not declare in a CREATE TABLE.
    private static String engineType(ResultSet row) throws SQLException {
        String type = row.getString("DATA_TYPE");
        long length = row.getLong("CHARACTER_MAXIMUM_LENGTH");
        boolean hasLength = !row.wasNull();
        long precision = row.getLong("NUMERIC_PRECISION");
        boolean hasPrecision = !row.wasNull();
        long scale = row.getLong("NUMERIC_SCALE");
        if (hasLength && type.contains("CHAR")) {
            return type + "(" + length + ")";
        }
        if (hasPrecision && ("NUMERIC".equals(type) || "DECIMAL".equals(type))) {
            return type + "(" + precision + "," + scale + ")";
        }
        return type;
    }

    private static Set<String> primaryKeysOf(Statement statement) throws SQLException {
        Set<String> keys = new HashSet<>();
        try (ResultSet rows = statement.executeQuery(
                "SELECT k.TABLE_NAME, k.COLUMN_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS c"
                        + " JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE k ON k.CONSTRAINT_SCHEMA = c.CONSTRAINT_SCHEMA"
                        + " AND k.CONSTRAINT_NAME = c.CONSTRAINT_NAME AND k.TABLE_NAME = c.TABLE_NAME"
                        + " WHERE c.TABLE_SCHEMA = 'DBO' AND c.CONSTRAINT_TYPE = 'PRIMARY KEY'")) {
            while (rows.next()) {
                keys.add(rows.getString("TABLE_NAME") + SEPARATOR + rows.getString("COLUMN_NAME"));
            }
        }
        return keys;
    }

    private static Map<String, SqlTableView.Reference> referencesOf(Statement statement) throws SQLException {
        Map<String, SqlTableView.Reference> references = new HashMap<>();
        try (ResultSet rows = statement.executeQuery(
                "SELECT k.TABLE_NAME AS CHILD_TABLE, k.COLUMN_NAME AS CHILD_COLUMN, p.TABLE_NAME AS PARENT_TABLE,"
                        + " p.COLUMN_NAME AS PARENT_COLUMN"
                        + " FROM INFORMATION_SCHEMA.REFERENTIAL_CONSTRAINTS r"
                        + " JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE k ON k.CONSTRAINT_SCHEMA = r.CONSTRAINT_SCHEMA"
                        + " AND k.CONSTRAINT_NAME = r.CONSTRAINT_NAME"
                        + " JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE p"
                        + " ON p.CONSTRAINT_SCHEMA = r.UNIQUE_CONSTRAINT_SCHEMA"
                        + " AND p.CONSTRAINT_NAME = r.UNIQUE_CONSTRAINT_NAME"
                        + " AND p.ORDINAL_POSITION = k.POSITION_IN_UNIQUE_CONSTRAINT"
                        + " WHERE r.CONSTRAINT_SCHEMA = 'DBO'")) {
            while (rows.next()) {
                references.put(rows.getString("CHILD_TABLE") + SEPARATOR + rows.getString("CHILD_COLUMN"),
                        new SqlTableView.Reference(rows.getString("PARENT_TABLE"), rows.getString("PARENT_COLUMN")));
            }
        }
        return references;
    }

    private SqlTableView describeTable(Statement statement, String table, List<ColumnInfo> columns,
            Set<String> primaryKeys, Map<String, SqlTableView.Reference> references, SqlSchemaTypes declared)
            throws SQLException {
        List<SqlTableView.Column> described = new ArrayList<>();
        List<String> keyColumns = new ArrayList<>();
        for (ColumnInfo column : columns) {
            String key = table + SEPARATOR + column.name();
            boolean primary = primaryKeys.contains(key);
            if (primary) {
                keyColumns.add(quote(column.name()));
            }
            described.add(new SqlTableView.Column(column.name(),
                    declared.typeOf(table, column.name()).orElse(column.engineType()), primary, column.nullable(),
                    references.get(key)));
        }
        int rowCount = countRows(statement, table);
        List<List<Object>> rows = firstRows(statement, table, keyColumns);
        return new SqlTableView(table, described, rows, rowCount, rowCount > MAX_ROWS_PER_TABLE);
    }

    private static int countRows(Statement statement, String table) throws SQLException {
        try (ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + quote(table))) {
            return rows.next() ? rows.getInt(1) : 0;
        }
    }

    // The first rows, in the order of the primary key so the same table is always shown the same way.
    private List<List<Object>> firstRows(Statement statement, String table, List<String> keyColumns)
            throws SQLException {
        String order = keyColumns.isEmpty() ? "" : " ORDER BY " + String.join(", ", keyColumns);
        List<List<Object>> shown = new ArrayList<>();
        try (ResultSet rows = statement.executeQuery(
                "SELECT TOP " + MAX_ROWS_PER_TABLE + " * FROM " + quote(table) + order)) {
            ResultSetMetaData metadata = rows.getMetaData();
            int count = metadata.getColumnCount();
            if (count > MAX_COLUMNS || count > properties.maxCells()) {
                throw new SqlOutputLimitException();
            }
            while (rows.next()) {
                List<Object> row = new ArrayList<>(count);
                for (int column = 1; column <= count; column++) {
                    Object value = SqlValues.normalize(rows.getObject(column), properties.maxValueChars());
                    row.add(value instanceof String text && text.length() > properties.maxValueChars()
                            ? text.substring(0, properties.maxValueChars()) : value);
                }
                shown.add(row);
            }
        }
        return shown;
    }

    // Writes a name between double quotes, the way the engine keeps it, so it is found exactly.
    private static String quote(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }
}
