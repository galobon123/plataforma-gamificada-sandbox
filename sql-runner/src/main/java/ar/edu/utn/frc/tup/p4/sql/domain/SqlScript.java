package ar.edu.utn.frc.tup.p4.sql.domain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * A script that passed the {@link SqlPolicy}. The engine only accepts this
 * type, and only the policy can create it, so no text reaches the database
 * without having been checked.
 */
@SuppressWarnings("PMD.CommentSize")
public final class SqlScript {

    /**
     * Characters of the digest that make the fingerprint.
     */
    private static final int FINGERPRINT_CHARS = 12;

    /**
     * The statements, one by one, without separators or comments.
     */
    private final List<String> statementList;

    /**
     * Digest of the original text, safe to log instead of the text.
     */
    private final String digest;

    /**
     * The original text, to turn the offset of an error into a line and a column.
     */
    private final String originalText;

    /**
     * Offset in the original text where each statement starts, empty when it is not known.
     */
    private final List<Integer> starts;

    /**
     * Whether each statement reaches the engine exactly as it was written, so an offset inside it
     * is an offset inside the original. False when a comment or a rewrite changed its text.
     */
    private final List<Boolean> verbatim;

    SqlScript(List<String> statements, String original) {
        this(statements, original, List.of(), List.of());
    }

    SqlScript(List<String> statements, String original, List<Integer> startOffsets, List<Boolean> isVerbatim) {
        this.statementList = List.copyOf(statements);
        this.digest = sha256(original);
        this.originalText = original;
        this.starts = List.copyOf(startOffsets);
        this.verbatim = List.copyOf(isVerbatim);
    }

    /**
     * The statements to run, in order.
     * @return the statements
     */
    public List<String> statements() {
        return statementList;
    }

    /**
     * The last statement, whose result an exercise of kind query compares.
     * @return the last statement
     */
    public String lastStatement() {
        return statementList.get(statementList.size() - 1);
    }

    /**
     * Short digest of the original script, for logs.
     * @return the first 12 hex characters of its SHA-256
     */
    public String fingerprint() {
        return digest.substring(0, FINGERPRINT_CHARS);
    }

    /**
     * Finds a place of the original script from a place inside one of the statements the engine ran.
     * @param statementIndex the index of the statement
     * @param offsetInStatement the offset inside the text the engine received
     * @return the line and the column, or null when the text of the statement was changed on its way
     *         to the engine (a comment inside it, a dialect rewrite) and the place can not be told
     */
    public SqlPosition positionOf(int statementIndex, int offsetInStatement) {
        boolean known = statementIndex >= 0 && statementIndex < starts.size() && verbatim.get(statementIndex)
                && offsetInStatement >= 0 && offsetInStatement <= statementList.get(statementIndex).length();
        return known ? SqlPosition.of(originalText, starts.get(statementIndex) + offsetInStatement) : null;
    }

    private static String sha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException("SHA-256 is not available", missing);
        }
    }
}
