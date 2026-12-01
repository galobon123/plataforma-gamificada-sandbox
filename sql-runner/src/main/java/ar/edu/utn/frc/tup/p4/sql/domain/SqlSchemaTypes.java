package ar.edu.utn.frc.tup.p4.sql.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The tables of a schema script in the order the professor declared them, and the type of each column
 * as the professor wrote it ({@code NVARCHAR(50)}, not the {@code CHARACTER VARYING(50)} the engine
 * keeps). It reads tokens of the {@code CREATE TABLE} statements and nothing else: what the tables
 * and columns are (keys, nullability, references) is read from the engine's catalog, and this class
 * only supplies the label of the type and the order.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidInstantiatingObjectsInLoops", "PMD.CognitiveComplexity",
        "PMD.AvoidLiteralsInIfCondition"})
public final class SqlSchemaTypes {

    /**
     * Words that end the type of a column definition.
     */
    private static final Set<String> TYPE_ENDS = Set.of("NOT", "NULL", "PRIMARY", "DEFAULT", "IDENTITY", "UNIQUE",
            "REFERENCES", "CHECK", "CONSTRAINT", "COLLATE", "AUTO_INCREMENT", "GENERATED", "FOREIGN", "KEY");

    /**
     * Words that begin a constraint of the table instead of a column.
     */
    private static final Set<String> TABLE_CONSTRAINTS = Set.of("CONSTRAINT", "PRIMARY", "FOREIGN", "UNIQUE", "CHECK",
            "INDEX", "KEY");

    /**
     * Table names in the order they were declared.
     */
    private final List<String> declaredOrder;

    /**
     * Type of each column, by upper case table name and upper case column name.
     */
    private final Map<String, Map<String, String>> types;

    private SqlSchemaTypes(List<String> order, Map<String, Map<String, String>> typeLabels) {
        this.declaredOrder = List.copyOf(order);
        this.types = typeLabels;
    }

    /**
     * Reads a schema script.
     * @param schema the DDL of the exercise
     * @return the tables and the types it declares; empty when the script can not be read
     */
    public static SqlSchemaTypes of(String schema) {
        List<String> order = new ArrayList<>();
        Map<String, Map<String, String>> types = new HashMap<>();
        List<SqlToken> tokens;
        try {
            tokens = SqlTokenizer.tokenize(schema).stream().filter(SqlToken::isSignificant).toList();
        } catch (SqlPolicyViolationException unreadable) {
            return new SqlSchemaTypes(List.of(), Map.of());
        }
        int index = 0;
        while (index < tokens.size()) {
            if (tokens.get(index).isWord("CREATE") && index + 1 < tokens.size() && tokens.get(index + 1).isWord("TABLE")) {
                index = readTable(tokens, index + 2, order, types);
            } else {
                index++;
            }
        }
        return new SqlSchemaTypes(order, types);
    }

    /**
     * The tables in the order they were declared.
     * @return the names, as written
     */
    public List<String> tableOrder() {
        return declaredOrder;
    }

    /**
     * The type of a column as it was written.
     * @param table the table name, any case
     * @param column the column name, any case
     * @return the type, empty when the column was not declared in a CREATE TABLE of the script
     */
    public Optional<String> typeOf(String table, String column) {
        Map<String, String> columns = types.get(key(table));
        return columns == null ? Optional.empty() : Optional.ofNullable(columns.get(key(column)));
    }

    // Reads one CREATE TABLE from the name; returns the index after its closing parenthesis.
    private static int readTable(List<SqlToken> tokens, int from, List<String> order,
            Map<String, Map<String, String>> types) {
        int index = from;
        String name = null;
        while (index < tokens.size() && !tokens.get(index).isSymbol("(")) {
            if (nameOf(tokens.get(index)) != null) {
                name = nameOf(tokens.get(index));
            }
            index++;
        }
        if (name == null || index >= tokens.size()) {
            return tokens.size();
        }
        Map<String, String> columns = new HashMap<>();
        int depth = 0;
        List<SqlToken> definition = new ArrayList<>();
        for (; index < tokens.size(); index++) {
            SqlToken token = tokens.get(index);
            if (token.isSymbol("(")) {
                depth++;
                if (depth == 1) {
                    continue;
                }
            } else if (token.isSymbol(")")) {
                depth--;
                if (depth == 0) {
                    addColumn(definition, columns);
                    index++;
                    break;
                }
            } else if (depth == 1 && token.isSymbol(",")) {
                addColumn(definition, columns);
                definition = new ArrayList<>();
                continue;
            }
            definition.add(token);
        }
        order.add(name);
        types.put(key(name), columns);
        return index;
    }

    // Adds the column of a definition (name, then type) unless it is a constraint of the table.
    private static void addColumn(List<SqlToken> definition, Map<String, String> columns) {
        if (definition.isEmpty() || definition.get(0).type() == SqlToken.Type.WORD
                && TABLE_CONSTRAINTS.contains(definition.get(0).name())) {
            return;
        }
        String column = nameOf(definition.get(0));
        StringBuilder type = new StringBuilder();
        int depth = 0;
        SqlToken previous = null;
        for (int index = 1; index < definition.size(); index++) {
            SqlToken token = definition.get(index);
            if (depth == 0 && token.type() == SqlToken.Type.WORD && TYPE_ENDS.contains(token.name())) {
                break;
            }
            if (token.isSymbol("(")) {
                depth++;
            } else if (token.isSymbol(")")) {
                depth--;
            }
            if (previous != null && previous.type() == SqlToken.Type.WORD && token.type() == SqlToken.Type.WORD) {
                type.append(' ');
            }
            type.append(token.text());
            previous = token;
        }
        if (column != null && !type.isEmpty()) {
            columns.put(key(column), type.toString());
        }
    }

    // The name an identifier token stands for, in the case it was written; null for any other token.
    private static String nameOf(SqlToken token) {
        return switch (token.type()) {
            case WORD -> token.text();
            case QUOTED_IDENTIFIER -> token.text().substring(1, token.text().length() - 1);
            default -> null;
        };
    }

    private static String key(String name) {
        return name.toUpperCase(Locale.ROOT);
    }
}
