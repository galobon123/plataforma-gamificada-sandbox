package ar.edu.utn.frc.tup.p4.runner.suites;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns the bytes of {@code suites.json} into the suites to run, refusing everything the format does not allow: an
 * unknown or repeated key at any level, a value of the wrong type and anything the records of the model reject.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.GodClass", "PMD.CognitiveComplexity", "PMD.PreserveStackTrace"})
final class SuitesJson {

    /** Keys of the top-level object. */
    private static final Set<String> TOP_KEYS = Set.of("schema", "suites");

    /** Keys of a suite. */
    private static final Set<String> SUITE_KEYS = Set.of("id", "classes", "methods", "timeout_seconds");

    /** Reads the JSON as a tree and refuses a repeated key. */
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .build();

    /** First byte of UTF-8 BOM. */
    private static final byte UTF8_BOM_1 = (byte) 0xEF;
    /** Second byte of UTF-8 BOM. */
    private static final byte UTF8_BOM_2 = (byte) 0xBB;
    /** Third byte of UTF-8 BOM. */
    private static final byte UTF8_BOM_3 = (byte) 0xBF;
    /** First byte of UTF-16 BE BOM, or second of LE. */
    private static final byte UTF16_BOM_1 = (byte) 0xFE;
    /** Second byte of UTF-16 BE BOM, or first of LE. */
    private static final byte UTF16_BOM_2 = (byte) 0xFF;
    /** Length of UTF-8 BOM. */
    private static final int UTF8_BOM_LEN = 3;
    /** Length of UTF-32 BOM. */
    private static final int UTF32_BOM_LEN = 4;
    /** Index 2 for BOM check. */
    private static final int IDX_2 = 2;
    /** Index 3 for BOM check. */
    private static final int IDX_3 = 3;

    private SuitesJson() {
    }

    /**
     * Parses and validates the content of the file.
     *
     * @param content the bytes of {@code suites.json}
     * @return the suites to run, in order
     * @throws InvalidSuitesException if the content breaks the format
     */
    static SuitesSpec parse(byte[] content) throws InvalidSuitesException {
        if (content.length >= UTF8_BOM_LEN && content[0] == UTF8_BOM_1 && content[1] == UTF8_BOM_2
                && content[IDX_2] == UTF8_BOM_3) {
            throw new InvalidSuitesException("suites.json must not start with a BOM");
        }
        if (content.length >= 2 && ((content[0] == UTF16_BOM_1 && content[1] == UTF16_BOM_2)
                || (content[0] == UTF16_BOM_2 && content[1] == UTF16_BOM_1))) {
            throw new InvalidSuitesException("suites.json must not start with a BOM");
        }
        if (content.length >= UTF32_BOM_LEN
                && ((content[0] == 0 && content[1] == 0 && content[IDX_2] == UTF16_BOM_1 && content[IDX_3] == UTF16_BOM_2)
                || (content[0] == UTF16_BOM_2 && content[1] == UTF16_BOM_1 && content[IDX_2] == 0 && content[IDX_3] == 0))) {
            throw new InvalidSuitesException("suites.json must not start with a BOM");
        }
        for (byte b : content) {
            if (b == 0) {
                throw new InvalidSuitesException("suites.json must not contain NUL bytes");
            }
        }
        String text;
        try {
            java.nio.charset.CharsetDecoder decoder = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
            text = decoder.decode(java.nio.ByteBuffer.wrap(content)).toString();
        } catch (java.nio.charset.CharacterCodingException e) {
            throw new InvalidSuitesException("suites.json is not valid UTF-8", e);
        }

        JsonNode root;
        try {
            root = MAPPER.readTree(text);
        } catch (JacksonException e) {
            // The cause is not chained on purpose: its message repeats the untrusted text without escaping it.
            var location = e.getLocation();
            String locationSuffix = location != null
                    ? " (line " + location.getLineNr() + ", column " + location.getColumnNr() + ")"
                    : "";
            throw new InvalidSuitesException(
                    "suites.json is not valid JSON: " + Untrusted.quote(e.getOriginalMessage()) + locationSuffix);
        }
        if (root == null || !root.isObject()) {
            throw new InvalidSuitesException("suites.json must be a JSON object");
        }
        requireKnownKeys(root, TOP_KEYS, "suites.json");
        JsonNode schema = root.get("schema");
        if (schema == null || !schema.isString() || !SuitesFile.SCHEMA.equals(schema.asString())) {
            String actual = schema != null && schema.isString() ? schema.asString()
                    : (schema != null ? schema.getNodeType().toString() : null);
            throw new InvalidSuitesException("schema must be \"" + SuitesFile.SCHEMA + "\" but was "
                    + Untrusted.quote(actual));
        }
        JsonNode suites = root.get("suites");
        if (suites == null || !suites.isArray()) {
            throw new InvalidSuitesException("suites must be an array");
        }
        List<SuiteSpec> parsed = new ArrayList<>();
        for (int i = 0; i < suites.size(); i++) {
            parsed.add(suite(suites.get(i), "suites[" + i + "]"));
        }
        try {
            return new SuitesSpec(parsed);
        } catch (IllegalArgumentException e) {
            throw new InvalidSuitesException("suites: " + e.getMessage(), e);
        }
    }

    private static SuiteSpec suite(JsonNode node, String where) throws InvalidSuitesException {
        if (!node.isObject()) {
            throw new InvalidSuitesException(where + " must be an object");
        }
        requireKnownKeys(node, SUITE_KEYS, where);
        String id = text(node.get("id"), where + ".id");
        List<String> classes = texts(node.get("classes"), where + ".classes", true);
        List<String> methods = texts(node.get("methods"), where + ".methods", false);
        JsonNode timeout = node.get("timeout_seconds");
        if (timeout == null || !timeout.isIntegralNumber() || !timeout.canConvertToLong()) {
            throw new InvalidSuitesException(
                    where + ".timeout_seconds is required and must be a whole number of seconds");
        }
        try {
            return new SuiteSpec(id, classes, methods, Duration.ofSeconds(timeout.asLong()));
        } catch (IllegalArgumentException e) {
            throw new InvalidSuitesException(where + ": " + e.getMessage(), e);
        }
    }

    private static void requireKnownKeys(JsonNode object, Set<String> known, String where)
            throws InvalidSuitesException {
        for (String key : object.propertyNames()) {
            if (!known.contains(key)) {
                throw new InvalidSuitesException(where + " has an unknown key " + Untrusted.quote(key));
            }
        }
    }

    private static String text(JsonNode node, String where) throws InvalidSuitesException {
        if (node == null || !node.isString()) {
            throw new InvalidSuitesException(where + " is required and must be a string");
        }
        return node.asString();
    }

    private static List<String> texts(JsonNode node, String where, boolean required) throws InvalidSuitesException {
        if (node == null) {
            if (required) {
                throw new InvalidSuitesException(where + " is required");
            }
            return List.of();
        }
        if (!node.isArray()) {
            throw new InvalidSuitesException(where + " must be an array of strings");
        }
        List<String> values = new ArrayList<>();
        for (int i = 0; i < node.size(); i++) {
            values.add(text(node.get(i), where + "[" + i + "]"));
        }
        return values;
    }
}
