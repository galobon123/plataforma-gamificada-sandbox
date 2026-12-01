package ar.edu.utn.frc.tup.p4.sql.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

/**
 * Splits an SQL script into tokens. Every rule of the policy reads tokens,
 * never the raw text, so a keyword inside a literal or a comment is not code
 * and code can not hide there. The tokenizer is deliberately stricter than the
 * engine: whatever it can not classify with certainty (variables, dollar
 * quoting, JDBC escapes, parameter markers, odd Unicode) is rejected instead
 * of guessed.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.CognitiveComplexity", "PMD.AvoidLiteralsInIfCondition"})
public final class SqlTokenizer {

    /**
     * Symbols the script may use between words and literals.
     */
    private static final String SYMBOLS = "(),.+-*/%=<>!|&^~:";

    /**
     * Source text.
     */
    private final String text;

    /**
     * Position of the next character to read.
     */
    private int position;

    /**
     * Tokens read so far.
     */
    private final List<SqlToken> tokens = new ArrayList<>();

    private SqlTokenizer(String source) {
        this.text = source;
    }

    /**
     * Tokenizes a script.
     * @param script the script text
     * @return every token in order, blanks and comments included
     * @throws SqlPolicyViolationException when the script has an unterminated literal or comment
     *         or a character the policy does not accept
     */
    public static List<SqlToken> tokenize(String script) {
        SqlTokenizer tokenizer = new SqlTokenizer(script);
        while (tokenizer.position < tokenizer.text.length()) {
            tokenizer.readNext();
        }
        return List.copyOf(tokenizer.tokens);
    }

    private void readNext() {
        char current = text.charAt(position);
        if (current == ' ' || current == '\t' || current == '\n' || current == '\r' || current == '\f') {
            readWhile(SqlToken.Type.WHITESPACE, SqlTokenizer::isBlank);
        } else if (current == '-' && peek(1) == '-') {
            readLineComment();
        } else if (current == '/' && peek(1) == '*') {
            readBlockComment();
        } else if (current == '\'') {
            readDelimited(SqlToken.Type.STRING, '\'', '\'', "string literal");
        } else if (current == '[') {
            readDelimited(SqlToken.Type.QUOTED_IDENTIFIER, '[', ']', "bracketed identifier");
        } else if (current == '"') {
            readDelimited(SqlToken.Type.QUOTED_IDENTIFIER, '"', '"', "quoted identifier");
        } else if (current == ';') {
            add(SqlToken.Type.SEMICOLON, 1);
        } else if (Character.isDigit(current) && current < '\u0080' || current == '.' && isDigit(peek(1))) {
            readNumber();
        } else if (isWordStart(current)) {
            readWord();
        } else if (SYMBOLS.indexOf(current) >= 0 || current == ']') {
            add(SqlToken.Type.SYMBOL, 1);
        } else if (current == '@') {
            throw failure("Variables are not supported: the character '@' is not allowed in the script",
                    new SqlError(SqlErrorCode.UNSUPPORTED_SYNTAX,
                            Map.of("construct", SqlConstruct.VARIABLES.name()), null), position);
        } else {
            throw failure("The character '" + printable(current) + "' is not allowed in the script",
                    SqlError.of(SqlErrorCode.UNKNOWN), position);
        }
    }

    // Reads a word. The engine decodes the escapes of U&"..." and U&'...' (as in \0041 for A), so a name
    // could be written in a form that no word list recognises: that prefix and UESCAPE are refused.
    private void readWord() {
        int start = position;
        readWhile(SqlToken.Type.WORD, SqlTokenizer::isWordPart);
        String word = text.substring(start, position);
        if ("UESCAPE".equalsIgnoreCase(word) || "U".equalsIgnoreCase(word) && startsUnicodeLiteral()) {
            throw failure("Unicode escapes in names and text are not allowed",
                    SqlError.of(SqlErrorCode.UNKNOWN), start);
        }
    }

    // Whether an ampersand, and then a quote, follow the position: U&"name" or U&'text'.
    private boolean startsUnicodeLiteral() {
        if (peek(0) != '&') {
            return false;
        }
        int next = position + 1;
        while (next < text.length() && isBlank(text.charAt(next))) {
            next++;
        }
        return next < text.length() && (text.charAt(next) == '"' || text.charAt(next) == '\'');
    }

    // A violation at an offset of the script.
    private SqlPolicyViolationException failure(String message, SqlError error, int offset) {
        return new SqlPolicyViolationException(message, error.withPosition(SqlPosition.of(text, offset)), null);
    }

    private SqlPolicyViolationException syntax(String message, int offset, String near) {
        return failure(message, new SqlError(SqlErrorCode.SYNTAX_ERROR, Map.of("near", near), null), offset);
    }

    private void readLineComment() {
        int start = position;
        while (position < text.length() && text.charAt(position) != '\n' && text.charAt(position) != '\r') {
            position++;
        }
        tokens.add(new SqlToken(SqlToken.Type.COMMENT, text.substring(start, position)));
    }

    private void readBlockComment() {
        int end = text.indexOf("*/", position + 2);
        if (end < 0) {
            throw syntax("A comment is opened with /* and never closed", position, "/*");
        }
        add(SqlToken.Type.COMMENT, end + 2 - position);
    }

    // Reads a literal between delimiters where a doubled closing delimiter is
    // an escaped one.
    private void readDelimited(SqlToken.Type type, char open, char close, String label) {
        int start = position;
        position++;
        while (position < text.length()) {
            char current = text.charAt(position);
            if (current == close && peek(1) == close) {
                position += 2;
            } else if (current == close) {
                position++;
                tokens.add(new SqlToken(type, text.substring(start, position)));
                return;
            } else if (current == '\0') {
                throw failure("The script contains a null character", SqlError.of(SqlErrorCode.UNKNOWN), position);
            } else {
                position++;
            }
        }
        throw syntax("A " + label + " is opened with " + open + " and never closed", start, String.valueOf(open));
    }

    private void readNumber() {
        int start = position;
        while (position < text.length()) {
            char current = text.charAt(position);
            boolean exponentSign = (current == '+' || current == '-') && position > start
                    && (text.charAt(position - 1) == 'e' || text.charAt(position - 1) == 'E')
                    && isDigit(peek(1)) && Character.isDigit(text.charAt(start));
            if (current < '\u0080' && (Character.isLetterOrDigit(current) || current == '.' || current == '_')
                    || exponentSign) {
                position++;
            } else {
                break;
            }
        }
        tokens.add(new SqlToken(SqlToken.Type.NUMBER, text.substring(start, position)));
    }

    private void readWhile(SqlToken.Type type, IntPredicate accepted) {
        int start = position;
        while (position < text.length() && accepted.test(text.charAt(position))) {
            position++;
        }
        tokens.add(new SqlToken(type, text.substring(start, position)));
    }

    private void add(SqlToken.Type type, int length) {
        tokens.add(new SqlToken(type, text.substring(position, position + length)));
        position += length;
    }

    private char peek(int offset) {
        return position + offset < text.length() ? text.charAt(position + offset) : '\0';
    }

    private static boolean isBlank(int c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isWordStart(char c) {
        return c == '_' || c == '#' || Character.isLetter(c);
    }

    private static boolean isWordPart(int c) {
        return c == '_' || c == '#' || Character.isLetterOrDigit(c);
    }

    private static String printable(char c) {
        return c < ' ' ? String.format("\\u%04x", (int) c) : String.valueOf(c);
    }
}
