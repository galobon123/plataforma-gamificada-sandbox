package ar.edu.utn.frc.tup.p4.agent.result;

import java.util.Objects;
import tools.jackson.core.io.JsonStringEncoder;

/**
 * Why a job is an {@code INFRA_ERROR}: a closed code and a bounded detail.
 *
 * @param code   one of the codes of D12
 * @param detail our own text, at most 256 bytes once escaped for JSON
 */
public record Cause(CauseCode code, String detail) {

    /** Most bytes of the detail once escaped for JSON and encoded in UTF-8. */
    public static final int MAX_DETAIL_BYTES = 256;

    /** Stands in for an unpaired surrogate, which cannot be encoded. */
    private static final int REPLACEMENT = 0xFFFD;

    /** Refuses a detail over the limit: use {@link #of} to build one. */
    public Cause {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(detail, "detail");
        if (escapedSize(detail) > MAX_DETAIL_BYTES) {
            throw new IllegalArgumentException("detail over " + MAX_DETAIL_BYTES + " escaped bytes");
        }
    }

    /**
     * Builds a cause, cutting the detail to the limit.
     *
     * @param code   the reason
     * @param detail the text, cut without splitting a character
     * @return the cause
     */
    public static Cause of(CauseCode code, String detail) {
        return new Cause(code, bounded(wellFormed(detail)));
    }

    private static String wellFormed(String text) {
        StringBuilder clean = new StringBuilder(text.length());
        int index = 0;
        while (index < text.length()) {
            int codePoint = text.codePointAt(index);
            boolean lone = Character.isSurrogate(text.charAt(index))
                    && Character.charCount(codePoint) == 1;
            clean.appendCodePoint(lone ? REPLACEMENT : codePoint);
            index += Character.charCount(codePoint);
        }
        return clean.toString();
    }

    private static String bounded(String detail) {
        // Escaping works character by character, so the escaped size of a
        // prefix is the sum of the escaped sizes of its code points.
        StringBuilder kept = new StringBuilder();
        int size = 0;
        int index = 0;
        while (index < detail.length()) {
            int codePoint = detail.codePointAt(index);
            String character = Character.toString(codePoint);
            int characterSize = escapedSize(character);
            if (size + characterSize > MAX_DETAIL_BYTES) {
                break;
            }
            kept.append(character);
            size += characterSize;
            index += Character.charCount(codePoint);
        }
        return kept.toString();
    }

    private static int escapedSize(String text) {
        return JsonStringEncoder.getInstance().quoteAsUTF8(text).length;
    }
}
