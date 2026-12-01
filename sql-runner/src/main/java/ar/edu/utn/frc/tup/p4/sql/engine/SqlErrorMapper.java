package ar.edu.utn.frc.tup.p4.sql.engine;

import ar.edu.utn.frc.tup.p4.sql.domain.SqlConstraint;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlError;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlErrorCode;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlPolicyViolationException;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlScript;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlToken;
import ar.edu.utn.frc.tup.p4.sql.domain.SqlTokenizer;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the error of the engine into an {@link SqlError}: a code, the values that explain it and,
 * when it can be told with certainty, the place in the script. The code comes from the error code
 * and the SQLState of the engine, never from the words of its message, which change with the
 * language of the server. The only text it reads are the names the engine quotes in the message.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidInstantiatingObjectsInLoops"})
final class SqlErrorMapper {

    /**
     * Largest edit distance at which a name is offered as a suggestion.
     */
    static final int MAX_SUGGESTION_DISTANCE = 2;

    /**
     * Longest word reported as the place of a syntax error.
     */
    private static final int MAX_NEAR_CHARS = 40;

    /**
     * Marker the engine writes in the statement where a syntax error is.
     */
    private static final String MARKER = "[*]";

    /**
     * Marker of the primary key in the message of a duplicate key: the engine words it as part of the
     * description of the violated index and does not translate it.
     */
    private static final String PRIMARY_KEY_MARK = "PRIMARY KEY ON";

    /** Error code 42000 of the engine. */
    private static final int H2_SYNTAX_ERROR_1 = 42000;

    /** Error code 42001 of the engine. */
    private static final int H2_SYNTAX_ERROR_2 = 42001;

    /** Error code 42102 of the engine. */
    private static final int H2_TABLE_NOT_FOUND = 42102;

    /** Error code 42103 of the engine. */
    private static final int H2_TABLE_NOT_FOUND_EMPTY_DATABASE = 42103;

    /** Error code 42104 of the engine. */
    private static final int H2_TABLE_NOT_FOUND_WITH_CANDIDATES = 42104;

    /** Error code 42122 of the engine. */
    private static final int H2_COLUMN_NOT_FOUND = 42122;

    /** Error code 90059 of the engine. */
    private static final int H2_AMBIGUOUS_COLUMN = 90059;

    /** Error code 23502 of the engine. */
    private static final int H2_NULL_NOT_ALLOWED = 23502;

    /** Error code 23503 of the engine. */
    private static final int H2_CHILD_EXISTS = 23503;

    /** Error code 23505 of the engine. */
    private static final int H2_DUPLICATE_KEY = 23505;

    /** Error code 23506 of the engine. */
    private static final int H2_PARENT_MISSING = 23506;

    /** Error code 23513 of the engine. */
    private static final int H2_CHECK_VIOLATED = 23513;

    /** Error code 23514 of the engine. */
    private static final int H2_CHECK_INVALID = 23514;

    /** Error code 22001 of the engine. */
    private static final int H2_VALUE_TOO_LONG = 22001;

    /** Error code 22003 of the engine. */
    private static final int H2_NUMERIC_OUT_OF_RANGE = 22003;

    /** Error code 22007 of the engine. */
    private static final int H2_INVALID_DATE_TIME = 22007;

    /** Error code 22012 of the engine. */
    private static final int H2_DIVISION_BY_ZERO = 22012;

    /** Error code 22018 of the engine. */
    private static final int H2_CONVERSION_FAILED = 22018;



    /**
     * First thing quoted in a message of the engine.
     */
    private static final Pattern QUOTED = Pattern.compile("\"((?:[^\"]|\"\")*)\"");

    /**
     * A character the engine could not print, written as a backslash and four hex digits.
     */
    private static final Pattern ESCAPE = Pattern.compile("\\\\([0-9a-fA-F]{4})");

    /**
     * Radix of the digits of an escaped character.
     */
    private static final int HEX = 16;

    /**
     * Word that follows the marker in a syntax error.
     */
    private static final Pattern NEAR_WORD = Pattern.compile("^[\\p{L}\\p{N}_#]+|^[^\\s\"]");

    /**
     * Tables and columns of the exercise, to suggest a name.
     * @param tables the table names
     * @param columns the column names
     */
    record Names(List<String> tables, List<String> columns) {
    }

    private SqlErrorMapper() {
    }

    /**
     * Describes an error of the engine.
     * @param error the error
     * @param script the script that was running, null when the error is not in the script of the student
     * @param statementIndex the index of the statement that failed in the script
     * @param names the names of the exercise, read only when a suggestion is needed
     * @return the code, its parameters and the position when known
     */
    static SqlError map(SQLException error, SqlScript script, int statementIndex, Supplier<Names> names) {
        SqlErrorCode code = codeOf(error.getErrorCode());
        String message = SqlErrors.original(error);
        String statement = script == null ? "" : script.statements().get(statementIndex);
        Map<String, Object> params = new LinkedHashMap<>();
        int offset = switch (code) {
            case SYNTAX_ERROR -> syntax(message, statement, params);
            case TABLE_NOT_FOUND, COLUMN_NOT_FOUND, AMBIGUOUS_COLUMN ->
                    notFound(code, message, statement, names, params);
            case CONSTRAINT_VIOLATION -> {
                params.put("constraint", constraintOf(error, message).name());
                yield -1;
            }
            default -> -1;
        };
        SqlError described = new SqlError(code, params, null);
        if (offset < 0 || script == null) {
            return described;
        }
        return described.withPosition(script.positionOf(statementIndex, offset));
    }

    // The name that was not found or is ambiguous, with the closest name of the exercise when there is one.
    // Returns the offset of the name in the statement, or -1 when it can not be told.
    private static int notFound(SqlErrorCode code, String message, String statement, Supplier<Names> names,
            Map<String, Object> params) {
        String name = lastSegment(firstQuoted(message));
        params.put("name", name);
        if (code != SqlErrorCode.AMBIGUOUS_COLUMN) {
            List<String> known = code == SqlErrorCode.TABLE_NOT_FOUND ? names.get().tables() : names.get().columns();
            suggest(name, known).ifPresent(suggestion -> params.put("suggestion", suggestion));
        }
        return onlyOccurrence(statement, name);
    }

    // The code of the engine for each error, grouped by what the student has to do about it.
    private static SqlErrorCode codeOf(int errorCode) {
        return switch (errorCode) {
            case H2_SYNTAX_ERROR_1, H2_SYNTAX_ERROR_2 -> SqlErrorCode.SYNTAX_ERROR;
            case H2_TABLE_NOT_FOUND, H2_TABLE_NOT_FOUND_EMPTY_DATABASE,
                    H2_TABLE_NOT_FOUND_WITH_CANDIDATES ->
                    SqlErrorCode.TABLE_NOT_FOUND;
            case H2_COLUMN_NOT_FOUND -> SqlErrorCode.COLUMN_NOT_FOUND;
            case H2_AMBIGUOUS_COLUMN -> SqlErrorCode.AMBIGUOUS_COLUMN;
            case H2_NULL_NOT_ALLOWED, H2_CHILD_EXISTS, H2_DUPLICATE_KEY, H2_PARENT_MISSING, H2_CHECK_VIOLATED,
                    H2_CHECK_INVALID ->
                    SqlErrorCode.CONSTRAINT_VIOLATION;
            case H2_VALUE_TOO_LONG, H2_NUMERIC_OUT_OF_RANGE, H2_INVALID_DATE_TIME, H2_CONVERSION_FAILED ->
                    SqlErrorCode.DATA_CONVERSION;
            case H2_DIVISION_BY_ZERO -> SqlErrorCode.DIVISION_BY_ZERO;
            case SqlErrors.STATEMENT_CANCELED -> SqlErrorCode.TIMEOUT;
            default -> SqlErrorCode.UNKNOWN;
        };
    }

    private static SqlConstraint constraintOf(SQLException error, String message) {
        return switch (error.getErrorCode()) {
            case H2_NULL_NOT_ALLOWED -> SqlConstraint.NOT_NULL;
            case H2_CHILD_EXISTS, H2_PARENT_MISSING -> SqlConstraint.FOREIGN_KEY;
            case H2_CHECK_VIOLATED, H2_CHECK_INVALID -> SqlConstraint.CHECK;
            default -> message.contains(PRIMARY_KEY_MARK) ? SqlConstraint.PRIMARY_KEY : SqlConstraint.UNIQUE;
        };
    }

    // Reads the marker the engine writes inside the quoted statement. Returns the offset of the marker
    // in the statement, or -1 when the statement the engine quotes is not the one that was sent.
    private static int syntax(String message, String statement, Map<String, Object> params) {
        int open = message.indexOf('"');
        int star = message.indexOf(MARKER);
        if (open < 0 || star < open) {
            params.put("near", "");
            return -1;
        }
        String before = decodeEscapes(message.substring(open + 1, star).replace("\"\"", "\""));
        String after = message.substring(star + MARKER.length());
        params.put("near", near(after));
        return statement.startsWith(before) ? before.length() : -1;
    }

    // The engine writes the characters it can not print, such as a line break, as a backslash and four hex digits.
    private static String decodeEscapes(String quoted) {
        Matcher escape = ESCAPE.matcher(quoted);
        return escape.replaceAll(found -> Matcher.quoteReplacement(
                String.valueOf((char) Integer.parseInt(found.group(1), HEX))));
    }

    // The word where the engine gave up: empty when it gave up at the end of the statement.
    private static String near(String after) {
        if (after.startsWith("\"\"")) {
            return "\"";
        }
        Matcher word = NEAR_WORD.matcher(after);
        if (!word.find()) {
            return "";
        }
        String found = word.group();
        return found.length() > MAX_NEAR_CHARS ? found.substring(0, MAX_NEAR_CHARS) : found;
    }

    private static String firstQuoted(String message) {
        Matcher quoted = QUOTED.matcher(message);
        return quoted.find() ? quoted.group(1).replace("\"\"", "\"") : "";
    }

    // The name without the qualifier the engine adds: e.salry is the column salry.
    private static String lastSegment(String name) {
        return name.substring(name.lastIndexOf('.') + 1);
    }

    // The offset of a name in the statement when it is written once, -1 when it is not or when it is
    // written more than once and there is no telling which one failed.
    private static int onlyOccurrence(String statement, String name) {
        String wanted = name.toUpperCase(Locale.ROOT);
        List<SqlToken> tokens;
        try {
            tokens = SqlTokenizer.tokenize(statement);
        } catch (SqlPolicyViolationException unreadable) {
            return -1;
        }
        int found = -1;
        int offset = 0;
        for (SqlToken token : tokens) {
            if (token.name() != null && token.name().equals(wanted)) {
                if (found >= 0) {
                    return -1;
                }
                found = offset;
            }
            offset += token.text().length();
        }
        return found;
    }


    /**
     * Finds the name of the exercise closest to a misspelled one.
     * @param name the name the student wrote
     * @param candidates the names of the exercise
     * @return the closest one at an edit distance of two or less, ignoring case; empty when none is
     */
    static Optional<String> suggest(String name, List<String> candidates) {
        String wanted = name.toLowerCase(Locale.ROOT);
        List<String> ordered = new ArrayList<>(candidates.stream().distinct().toList());
        ordered.sort(Comparator.comparing((String candidate) -> candidate.toLowerCase(Locale.ROOT))
                .thenComparing(Comparator.naturalOrder()));
        String best = null;
        int bestDistance = MAX_SUGGESTION_DISTANCE + 1;
        for (String candidate : ordered) {
            int distance = distance(wanted, candidate.toLowerCase(Locale.ROOT));
            if (distance > 0 && distance < bestDistance) {
                best = candidate;
                bestDistance = distance;
            }
        }
        return Optional.ofNullable(best);
    }

    // Levenshtein distance: the fewest insertions, deletions and replacements that turn one text into the other.
    static int distance(String from, String to) {
        int[] previous = new int[to.length() + 1];
        for (int column = 0; column <= to.length(); column++) {
            previous[column] = column;
        }
        for (int row = 1; row <= from.length(); row++) {
            int[] current = new int[to.length() + 1];
            current[0] = row;
            for (int column = 1; column <= to.length(); column++) {
                int replace = previous[column - 1] + (from.charAt(row - 1) == to.charAt(column - 1) ? 0 : 1);
                current[column] = Math.min(replace, Math.min(previous[column], current[column - 1]) + 1);
            }
            previous = current;
        }
        return previous[to.length()];
    }
}
