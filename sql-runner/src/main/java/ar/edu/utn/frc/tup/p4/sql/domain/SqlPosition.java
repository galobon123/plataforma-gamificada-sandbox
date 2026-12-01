package ar.edu.utn.frc.tup.p4.sql.domain;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A place in the script of the student.
 * @param line the line, from 1
 * @param column the column, from 1, in characters
 */
@SuppressWarnings("PMD.CommentSize")
public record SqlPosition(
        @JsonProperty("line") int line,
        @JsonProperty("column") int column) {

    /**
     * The character that ends a line.
     */
    private static final char LINE_FEED = (char) 10;

    /**
     * Finds the line and the column of a character.
     * @param text the script
     * @param offset the index of the character in the script
     * @return its position
     */
    public static SqlPosition of(String text, int offset) {
        int bounded = Math.max(0, Math.min(offset, text.length()));
        int line = 1;
        int lineStart = 0;
        for (int index = 0; index < bounded; index++) {
            if (text.charAt(index) == LINE_FEED) {
                line++;
                lineStart = index + 1;
            }
        }
        return new SqlPosition(line, bounded - lineStart + 1);
    }
}
