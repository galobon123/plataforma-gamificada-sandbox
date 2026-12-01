package ar.edu.utn.frc.tup.p4.sqlcontract;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Exact numeric wire handling and bounded protocol constants, without an SQL engine. */
public final class SqlJson {
    /** Largest input accepted by both transport and runner. */
    public static final int MAX_INPUT_BYTES = 1_048_576;
    /** Largest uncompressed report accepted by either peer. */
    public static final int MAX_REPORT_BYTES = 1_048_576;
    /** Maximum durable attempt/version identity. */
    public static final int MAX_CONTEXT_CHARS = 200;
    /** Shared mapper; comparison still happens before any SQL values cross JSON. */
    public static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();

    private SqlJson() {
    }

    /** SHA-256 of immutable protocol content.
     * @param text content
     * @return lowercase hexadecimal digest
     */
    public static String digest(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 is required by the SQL protocol", unavailable);
        }
    }
}
