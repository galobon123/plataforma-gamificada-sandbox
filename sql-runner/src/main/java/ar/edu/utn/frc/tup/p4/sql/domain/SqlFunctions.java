package ar.edu.utn.frc.tup.p4.sql.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The functions a script may call. The engine has hundreds of built-in functions and some of them can
 * not be cancelled once they run (a hash with billions of iterations kept a thread busy for minutes),
 * so a black list can never be complete: this is a white list. A name followed by an opening
 * parenthesis is a call, and it is refused unless it is on the list, or it is a keyword, a type or the
 * name of an object that the statement defines or fills (for instance the table of an
 * {@code INSERT INTO t (a, b)}).
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass"})
public final class SqlFunctions {

    /**
     * Functions allowed in every script.
     */
    private static final Set<String> LISTED = Set.of(
            // aggregates
            "COUNT", "SUM", "AVG", "MIN", "MAX",
            // text
            "LENGTH", "LEN", "UPPER", "LOWER", "SUBSTRING", "SUBSTR", "TRIM", "LTRIM", "RTRIM", "CONCAT",
            "REPLACE", "LPAD", "RPAD", "LEFT", "RIGHT", "CHARINDEX", "REPEAT", "SPACE", "REPLICATE",
            // numbers
            "ROUND", "ABS", "MOD", "CEIL", "CEILING", "FLOOR", "POWER", "SQRT", "SIGN",
            // dates
            "GETDATE", "NOW", "DATEADD", "DATEDIFF", "DATEPART", "YEAR", "MONTH", "DAY", "EXTRACT",
            // conversion and conditions
            "COALESCE", "NULLIF", "ISNULL", "IIF", "CAST", "CONVERT",
            // ranking
            "ROW_NUMBER", "RANK", "DENSE_RANK",
            // row generators, whose arguments the policy bounds
            "SYSTEM_RANGE", "GENERATE_SERIES");

    /**
     * Types that may follow AS and take a parenthesis, as in CAST(x AS VARCHAR(10)).
     */
    private static final Set<String> TYPES = Set.of(
            "VARCHAR", "NVARCHAR", "CHAR", "NCHAR", "DECIMAL", "DEC", "NUMERIC", "FLOAT", "REAL", "DATETIME",
            "DATETIME2", "TIME", "TIMESTAMP", "VARBINARY", "BINARY", "CHARACTER", "VARCHAR2", "NUMBER", "DOUBLE",
            "INT", "INTEGER", "BIGINT", "SMALLINT", "TINYINT", "BIT", "CLOB", "BLOB");

    /**
     * Keywords and types that may be followed by a parenthesis without being a call.
     */
    private static final Set<String> SYNTAX = Set.of(
            "AS", "IN", "NOT", "EXISTS", "ANY", "ALL", "SOME", "ON", "AND", "OR", "WHERE", "HAVING", "VALUES",
            "SELECT", "FROM", "JOIN", "UNION", "INTERSECT", "EXCEPT", "WHEN", "THEN", "ELSE", "CASE", "BETWEEN",
            "LIKE", "SET", "BY", "OVER", "PARTITION", "WITH", "USING", "KEY", "UNIQUE", "CHECK", "DEFAULT",
            "IDENTITY", "TOP", "DISTINCT", "ADD", "COLUMN", "CONSTRAINT", "REFERENCES", "INTO", "IS", "ESCAPE",
            "ORDER", "GROUP", "VARCHAR", "NVARCHAR", "CHAR", "NCHAR", "DECIMAL", "DEC", "NUMERIC", "FLOAT", "REAL", "DATETIME",
            "DATETIME2", "TIME", "TIMESTAMP", "VARBINARY", "BINARY");

    /**
     * Position before which TABLE or INDEX must appear in CREATE and ALTER statements: CREATE UNIQUE INDEX.
     */
    private static final int TABLE_OR_INDEX_LIMIT = 3;

    private SqlFunctions() {
    }

    /**
     * The functions that a script may call.
     * @return the names, in upper case
     */
    public static Set<String> allowed() {
        return LISTED;
    }

    /**
     * Finds the first call of a function that is not on the list.
     * @param tokens the significant tokens of one statement
     * @return the index of the name token of the call, or -1 when every call is allowed
     */
    static int firstUnlisted(List<SqlToken> tokens) {
        Set<Integer> objects = objectNames(tokens);
        for (int index = 0; index < tokens.size() - 1; index++) {
            SqlToken token = tokens.get(index);
            if (token.name() != null && tokens.get(index + 1).isSymbol("(") && !objects.contains(index)
                    && !isListed(token, previous(tokens, index))) {
                return index;
            }
        }
        return -1;
    }

    private static boolean isListed(SqlToken token, SqlToken previous) {
        if (previous != null && previous.isWord("AS")) {
            // After AS a parenthesis follows a type (CAST(x AS VARCHAR(10))) or a listed call
            // (c INT AS ROUND(a)); anything else is a call that is not on the list.
            if (token.type() == SqlToken.Type.QUOTED_IDENTIFIER) {
                return LISTED.contains(token.name());
            }
            return TYPES.contains(token.name()) || LISTED.contains(token.name());
        }
        if (token.type() == SqlToken.Type.QUOTED_IDENTIFIER) {
            return LISTED.contains(token.name());
        }
        return LISTED.contains(token.name()) || SYNTAX.contains(token.name());
    }

    private static SqlToken previous(List<SqlToken> tokens, int index) {
        return index > 0 ? tokens.get(index - 1) : null;
    }

    // Indexes of the names that the statement itself defines or fills and that a parenthesis follows:
    // the table of an INSERT, CREATE TABLE and ALTER TABLE, the table of a CREATE INDEX, the table that a
    // REFERENCES points to and the common table expressions of a WITH.
    private static Set<Integer> objectNames(List<SqlToken> tokens) {
        Set<Integer> names = new HashSet<>();
        SqlToken first = tokens.get(0);
        if (first.isWord("INSERT")) {
            addQualified(tokens, tokens.size() > 1 && tokens.get(1).isWord("INTO") ? 2 : 1, names);
        } else if (first.isWord("CREATE") || first.isWord("ALTER")) {
            addTableOfDefinition(tokens, names);
        } else if (first.isWord("WITH")) {
            addCommonTableExpressions(tokens, names);
        }
        for (int index = 0; index < tokens.size() - 1; index++) {
            if (tokens.get(index).isWord("REFERENCES")) {
                addQualified(tokens, index + 1, names);
            }
        }
        return names;
    }

    private static void addTableOfDefinition(List<SqlToken> tokens, Set<Integer> names) {
        for (int index = 1; index < tokens.size() - 1 && index < TABLE_OR_INDEX_LIMIT; index++) {
            if (tokens.get(index).isWord("TABLE")) {
                addQualified(tokens, index + 1, names);
                return;
            }
            if (tokens.get(index).isWord("INDEX")) {
                for (int on = index; on < tokens.size() - 1; on++) {
                    if (tokens.get(on).isWord("ON")) {
                        addQualified(tokens, on + 1, names);
                        return;
                    }
                }
            }
        }
    }

    // Adds the last name of a possibly qualified name that starts at the index: dbo.t is the name t.
    private static void addQualified(List<SqlToken> tokens, int start, Set<Integer> names) {
        int index = start;
        while (index + 2 < tokens.size() && tokens.get(index + 1).isSymbol(".")) {
            index += 2;
        }
        if (index < tokens.size() && tokens.get(index).name() != null) {
            names.add(index);
        }
    }

    // Walks WITH name [(columns)] AS (query) [, ...]: the names are not calls.
    private static void addCommonTableExpressions(List<SqlToken> tokens, Set<Integer> names) {
        int index = 1;
        while (index < tokens.size() && tokens.get(index).name() != null) {
            names.add(index);
            index++;
            if (index < tokens.size() && tokens.get(index).isSymbol("(")) {
                index = closeOf(tokens, index) + 1;
            }
            if (index + 1 >= tokens.size() || !tokens.get(index).isWord("AS")
                    || !tokens.get(index + 1).isSymbol("(")) {
                return;
            }
            index = closeOf(tokens, index + 1) + 1;
            if (index >= tokens.size() || !tokens.get(index).isSymbol(",")) {
                return;
            }
            index++;
        }
    }

    private static int closeOf(List<SqlToken> tokens, int open) {
        int depth = 0;
        for (int index = open; index < tokens.size(); index++) {
            if (tokens.get(index).isSymbol("(")) {
                depth++;
            } else if (tokens.get(index).isSymbol(")")) {
                depth--;
                if (depth == 0) {
                    return index;
                }
            }
        }
        return tokens.size() - 1;
    }
}
