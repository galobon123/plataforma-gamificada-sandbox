package ar.edu.utn.frc.tup.p4.sql.domain;

import java.util.Locale;

/**
 * One lexical element of an SQL script. Text inside literals and comments
 * is kept apart from the words, so no rule ever reads it as code.
 * @param type the kind of element
 * @param text the exact source text of the element, quotes and brackets included
 */
public record SqlToken(Type type, String text) {

    /**
     * Kinds of lexical element.
     */
    public enum Type {
        /** A keyword, function name or unquoted identifier. */
        WORD,
        /** An identifier written between square brackets or double quotes. */
        QUOTED_IDENTIFIER,
        /** A text literal between single quotes. */
        STRING,
        /** A numeric literal. */
        NUMBER,
        /** Operators and punctuation other than the statement separator. */
        SYMBOL,
        /** The statement separator. */
        SEMICOLON,
        /** Blanks and line breaks. */
        WHITESPACE,
        /** A line or block comment. */
        COMMENT
    }

    /**
     * Tells whether the token carries meaning, that is, it is neither a blank
     * nor a comment.
     * @return true for every token but whitespace and comments
     */
    public boolean isSignificant() {
        return type != Type.WHITESPACE && type != Type.COMMENT;
    }

    /**
     * Tells whether the token is a given unquoted word, ignoring case.
     * @param word the word, in upper case
     * @return true when the token is that word
     */
    public boolean isWord(String word) {
        return type == Type.WORD && text.equalsIgnoreCase(word);
    }

    /**
     * Tells whether the token is a given symbol.
     * @param symbol the symbol text
     * @return true when the token is that symbol
     */
    public boolean isSymbol(String symbol) {
        return type == Type.SYMBOL && text.equals(symbol);
    }

    /**
     * The name an identifier-like token stands for, upper case and without
     * its brackets or quotes.
     * @return the normalized name, or null for tokens that are not identifiers
     */
    public String name() {
        return switch (type) {
            case WORD -> text.toUpperCase(Locale.ROOT);
            case QUOTED_IDENTIFIER -> text.substring(1, text.length() - 1).toUpperCase(Locale.ROOT);
            default -> null;
        };
    }
}
