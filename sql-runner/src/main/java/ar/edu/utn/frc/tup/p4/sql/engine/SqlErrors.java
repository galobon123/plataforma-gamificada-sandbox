package ar.edu.utn.frc.tup.p4.sql.engine;

import java.sql.SQLException;
import java.util.regex.Pattern;

/**
 * Turns the error of the engine into a message that is safe to show to a
 * student: only the explanation, in English, without the SQL text, error
 * codes, file paths or stack traces.
 */
@SuppressWarnings("PMD.CommentSize")
public final class SqlErrors {

    /**
     * Error code of the engine for a statement cancelled or timed out.
     */
    public static final int STATEMENT_CANCELED = 57014;

    /**
     * Longest message returned.
     */
    private static final int MAX_CHARS = 300;

    /**
     * Marker after which the engine appends the statement and its error code.
     */
    private static final String STATEMENT_MARKER = "; SQL statement";

    /**
     * Error code suffix of the engine, such as {@code [42102-240]}.
     */
    private static final Pattern CODE_SUFFIX = Pattern.compile("\\s*\\[\\d+-\\d+]\\s*$");

    /**
     * Absolute file paths, Windows or Unix.
     */
    private static final Pattern PATH = Pattern.compile("(?:[A-Za-z]:[\\\\/]|(?<=[\\s\"'(])/)[^\\s\"';)]+");

    private SqlErrors() {
    }

    /**
     * Builds the message for the student.
     * @param error the error of the engine
     * @return the explanation, never empty
     */
    public static String sanitize(SQLException error) {
        String text = englishMessage(error);
        int statement = text.indexOf(STATEMENT_MARKER);
        if (statement >= 0) {
            text = text.substring(0, statement);
        }
        text = CODE_SUFFIX.matcher(text).replaceAll("");
        text = PATH.matcher(text).replaceAll("<path>");
        text = text.replaceAll("\\s+", " ").strip();
        if (text.isEmpty()) {
            return "The statement failed";
        }
        return text.length() > MAX_CHARS ? text.substring(0, MAX_CHARS) + "..." : text;
    }

    /**
     * The message of the engine in English, as it is, for the code that reads the names in it.
     * @param error the error of the engine
     * @return the message
     */
    public static String original(SQLException error) {
        return englishMessage(error);
    }

    // The message of the engine in English. The engine translates its messages to the language of
    // the server and appends the English text, so the original is asked for first.
    private static String englishMessage(SQLException error) {
        try {
            Object original = error.getClass().getMethod("getOriginalMessage").invoke(error);
            if (original instanceof String text && !text.isBlank()) {
                return text;
            }
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            return String.valueOf(error.getMessage());
        }
        return String.valueOf(error.getMessage());
    }
}
