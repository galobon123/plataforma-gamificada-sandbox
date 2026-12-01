package ar.edu.utn.frc.tup.p4.runner.suites;

/**
 * Escapes untrusted values for inclusion in error messages.
 */
@SuppressWarnings("PMD.CommentSize")
public final class Untrusted {

    /** Appended to the text {@link #lines(String, int)} had to cut. */
    public static final String CUT_MARKER = "\n... truncated";

    /** Max length of quoted value before truncation. */
    private static final int MAX_LENGTH = 80;

    /** Extra capacity for escaped characters. */
    private static final int EXTRA_CAPACITY = 16;

    /** Highest code point of the Basic Multilingual Plane, the ones a four-digit escape can write. */
    private static final int MAX_BMP = 0xFFFF;

    private Untrusted() {
    }

    /**
     * Truncates the value to 80 code points (appending "..."), escapes
     * control, format, and separator characters (except plain space), and escapes quotes and backslashes.
     * Escaped non-printable code points are written as \\uXXXX or \\u{XXXXX}.
     * The result is wrapped in double quotes.
     *
     * @param value the string to escape
     * @return the escaped and quoted string
     */
    public static String quote(String value) {
        return quote(value, MAX_LENGTH);
    }

    /**
     * Truncates the value to {@code maxLength} code points (appending "..."), escapes
     * control, format, and separator characters (except plain space), and escapes quotes and backslashes.
     * Escaped non-printable code points are written as \\uXXXX or \\u{XXXXX}.
     * The result is wrapped in double quotes.
     *
     * @param value     the string to escape
     * @param maxLength maximum length in code points before truncation
     * @return the escaped and quoted string
     */
    public static String quote(String value, int maxLength) {
        if (value == null) {
            return "null";
        }
        // The cut is made on code points: a cut in the middle of a surrogate pair would leave half of a character.
        String toProcess = value.codePointCount(0, value.length()) > maxLength
                ? value.substring(0, value.offsetByCodePoints(0, maxLength)) + "..."
                : value;
        StringBuilder sb = new StringBuilder(toProcess.length() + EXTRA_CAPACITY);
        sb.append('"');
        toProcess.codePoints().forEach(cp -> {
            if (cp == '\\' || cp == '"') {
                sb.append('\\').appendCodePoint(cp);
            } else if (isPrintable(cp)) {
                sb.appendCodePoint(cp);
            } else {
                sb.append(escape(cp));
            }
        });
        sb.append('"');
        return sb.toString();
    }

    /**
     * Multi-line variant of {@link #quote(String)} for text a reader sees as is, such as compiler diagnostics. Line
     * feeds and tabs stay, carriage returns are dropped (a CRLF ends up as a line feed), and every other code point
     * that {@code quote} escapes is written as \\uXXXX or \\u{XXXXX}. Quotes and backslashes stay as they are, since the
     * text is not quoted. The result keeps the head of the text: when it would pass {@code maxChars}, it stops at the
     * last code point that fits and ends with {@link #CUT_MARKER}.
     *
     * @param value    the text, or null
     * @param maxChars most characters of the result, not counting the cut marker
     * @return the escaped text
     */
    public static String lines(String value, int maxChars) {
        if (value == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder(Math.min(value.length(), maxChars) + EXTRA_CAPACITY);
        int index = 0;
        while (index < value.length()) {
            int cp = value.codePointAt(index);
            index += Character.charCount(cp);
            String piece = linePiece(cp);
            if (sb.length() + piece.length() > maxChars) {
                return sb.append(CUT_MARKER).toString();
            }
            sb.append(piece);
        }
        return sb.toString();
    }

    // What one code point becomes in lines(): nothing for a carriage return (a CRLF keeps its line feed), itself
    // for a line feed, a tab or a printable code point, and its escape otherwise.
    private static String linePiece(int cp) {
        if (isDroppedFromLines(cp)) {
            return "";
        }
        return isKeptInLines(cp) ? Character.toString(cp) : escape(cp);
    }

    private static boolean isDroppedFromLines(int cp) {
        return cp == '\r';
    }

    private static boolean isKeptInLines(int cp) {
        return cp == '\n' || cp == '\t' || isPrintable(cp);
    }

    private static String escape(int cp) {
        return cp <= MAX_BMP ? String.format("\\u%04x", cp) : String.format("\\u{%x}", cp);
    }

    private static boolean isPrintable(int cp) {
        int type = Character.getType(cp);
        return type != Character.UNASSIGNED
                && type != Character.CONTROL
                && type != Character.FORMAT
                && type != Character.PRIVATE_USE
                && type != Character.SURROGATE
                && type != Character.LINE_SEPARATOR
                && type != Character.PARAGRAPH_SEPARATOR
                && (type != Character.SPACE_SEPARATOR || cp == ' ');
    }
}
