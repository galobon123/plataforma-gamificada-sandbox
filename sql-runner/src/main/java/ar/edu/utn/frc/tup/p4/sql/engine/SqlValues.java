package ar.edu.utn.frc.tup.p4.sql.engine;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Blob;
import java.sql.Clob;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;

/**
 * Brings the values a result set returns to the four shapes the comparison
 * knows: null, {@link BigDecimal}, {@link Boolean} and {@link String}. Dates
 * and times are written in ISO 8601 and binary values in hexadecimal. A floating
 * NaN or infinity is written as {@code NaN}, {@code Infinity} or {@code -Infinity}.
 */
@SuppressWarnings("PMD.CommentSize")
final class SqlValues {

    private SqlValues() {
    }

    /**
     * Normalizes a value read from a result set.
     * @param raw the value as the driver returned it
     * @param maxChars longest text kept; longer values are cut one character past the limit so the
     *        caller can tell they were cut
     * @return null, a BigDecimal, a Boolean or a String
     * @throws SQLException when a large object can not be read
     */
    static Object normalize(Object raw, int maxChars) throws SQLException {
        Object value;
        if (raw == null || raw instanceof Boolean || raw instanceof String) {
            value = raw;
        } else if (isNonFinite(raw)) {
            // NaN and the infinities have no BigDecimal form; SQRT(-1) or POWER(10, 400) is a valid student
            // result, not a broken run, so it is kept as the engine's own spelling instead of failing the report.
            value = raw.toString();
        } else if (raw instanceof BigDecimal || raw instanceof BigInteger || raw instanceof Number) {
            value = number(raw);
        } else if (raw instanceof Clob clob) {
            value = clob.getSubString(1, (int) Math.min(clob.length(), maxChars + 1L));
        } else if (raw instanceof Blob blob) {
            value = HexFormat.of().formatHex(blob.getBytes(1, (int) Math.min(blob.length(), maxChars / 2 + 1L)));
        } else if (raw instanceof byte[] bytes) {
            value = HexFormat.of().formatHex(bytes, 0, Math.min(bytes.length, maxChars / 2 + 1));
        } else {
            value = temporalOrText(raw);
        }
        if (value instanceof String text && text.length() > maxChars + 1) {
            return text.substring(0, maxChars + 1);
        }
        return value;
    }

    private static boolean isNonFinite(Object raw) {
        return raw instanceof Double real && !Double.isFinite(real)
                || raw instanceof Float single && !Float.isFinite(single);
    }

    private static BigDecimal number(Object raw) {
        if (raw instanceof BigDecimal decimal) {
            return decimal;
        }
        if (raw instanceof BigInteger integer) {
            return new BigDecimal(integer);
        }
        if (raw instanceof Double || raw instanceof Float) {
            return new BigDecimal(raw.toString());
        }
        return BigDecimal.valueOf(((Number) raw).longValue());
    }

    private static String temporalOrText(Object raw) {
        if (raw instanceof LocalDate date) {
            return date.format(DateTimeFormatter.ISO_LOCAL_DATE);
        }
        if (raw instanceof LocalDateTime dateTime) {
            return dateTime.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        }
        if (raw instanceof LocalTime time) {
            return time.format(DateTimeFormatter.ISO_LOCAL_TIME);
        }
        if (raw instanceof OffsetDateTime offset) {
            return offset.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME);
        }
        if (raw instanceof ZonedDateTime zoned) {
            return zoned.format(DateTimeFormatter.ISO_ZONED_DATE_TIME);
        }
        if (raw instanceof OffsetTime offsetTime) {
            return offsetTime.format(DateTimeFormatter.ISO_OFFSET_TIME);
        }
        return String.valueOf(raw);
    }
}
