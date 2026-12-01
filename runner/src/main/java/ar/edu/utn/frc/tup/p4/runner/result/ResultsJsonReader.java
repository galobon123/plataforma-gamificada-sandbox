package ar.edu.utn.frc.tup.p4.runner.result;

import com.fasterxml.jackson.annotation.Nulls;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads results.json back into {@link RunnerResults}: the agent's side of
 * the contract that {@link ResultsJsonWriter} writes.
 */
// The file comes out of the container where the student's code ran, so it is
// read as hostile input: one JSON object, no duplicate keys, nothing after
// it, exactly the v1 schema, no unknown, missing or null fields, no number or
// boolean where the writer puts a string, and results that RunnerResults
// accepts. Anything else is refused with a fixed message. The cause keeps the
// original stack trace but not its message (RedactedCause): Jackson's messages
// quote the offending key or value, and a logged trace would copy them.
public final class ResultsJsonReader {

    /** The input is not exactly one well-formed JSON object. */
    static final String NOT_A_JSON_OBJECT = "results.json is not a single well-formed JSON object";
    /** The {@code schema} key is missing or names another version. */
    static final String UNSUPPORTED_SCHEMA = "results.json does not declare the schema " + ResultsJsonWriter.SCHEMA;
    /** A key is unknown, missing, null or of the wrong type. */
    static final String UNEXPECTED_SHAPE = "results.json does not match the shape of " + ResultsJsonWriter.SCHEMA;
    /** The records contradict each other. */
    static final String CONTRADICTORY_RESULTS = "results.json reports contradictory results";

    /** Same snake_case keys as the writer, every lenient default off. */
    private final JsonMapper mapper;

    /**
     * Creates a reader that refuses anything outside the v1 contract.
     */
    public ResultsJsonReader() {
        // FAIL_ON_TRAILING_TOKENS is already on by default in Jackson 3; it is
        // enabled to state the intent and to survive a change of that default.
        this.mapper = JsonMapper.builder()
                .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
                .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
                .enable(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
                .withCoercionConfigDefaults(config -> config
                        .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                        .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
                .changeDefaultNullHandling(handling -> handling.withContentNulls(Nulls.FAIL))
                .build();
    }

    /**
     * Reads the content of results.json.
     *
     * @param json the bytes of the file, as read by the agent
     * @return the results, already validated as a whole
     * @throws InvalidResultsException if the bytes are not a valid v1 file
     */
    public RunnerResults parse(byte[] json) throws InvalidResultsException {
        JsonNode root = readObject(json);
        String schema = requireSupportedSchema(root);
        return toResults(toDocument(root, schema));
    }

    private JsonNode readObject(byte[] json) throws InvalidResultsException {
        JsonNode root;
        try {
            root = mapper.readValue(json, JsonNode.class);
        } catch (JacksonException e) {
            throw new InvalidResultsException(NOT_A_JSON_OBJECT, RedactedCause.of(e));
        }
        if (root == null || !root.isObject()) {
            throw new InvalidResultsException(NOT_A_JSON_OBJECT);
        }
        return root;
    }

    private static String requireSupportedSchema(JsonNode root) throws InvalidResultsException {
        JsonNode schema = root.get("schema");
        if (schema == null || !schema.isString()) {
            throw new InvalidResultsException(UNSUPPORTED_SCHEMA);
        }
        String version = schema.asString();
        if (!ResultsJsonWriter.SCHEMA_V1.equals(version) && !ResultsJsonWriter.SCHEMA_V2.equals(version)) {
            throw new InvalidResultsException(UNSUPPORTED_SCHEMA);
        }
        return version;
    }

    private ResultsJsonWriter.Document toDocument(JsonNode root, String schema) throws InvalidResultsException {
        try {
            if (ResultsJsonWriter.SCHEMA_V2.equals(schema)) {
                return mapper.treeToValue(root, ResultsJsonWriter.FileDocumentV2.class);
            }
            return mapper.treeToValue(root, ResultsJsonWriter.FileDocumentV1.class);
        } catch (JacksonException e) {
            throw new InvalidResultsException(UNEXPECTED_SHAPE, RedactedCause.of(e));
        }
    }

    private static RunnerResults toResults(ResultsJsonWriter.Document document) throws InvalidResultsException {
        try {
            return new RunnerResults(
                    document.compilationStatus(), document.compilationReason(),
                    document.toSuiteResults(), document.toInvocations());
        } catch (IllegalArgumentException e) {
            throw new InvalidResultsException(CONTRADICTORY_RESULTS, RedactedCause.of(e));
        }
    }
}
