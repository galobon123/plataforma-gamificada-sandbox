package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.grading.domain.InvalidAgentResultException;
import ar.edu.utn.frc.tup.p4.grading.domain.ResultEnvelope;
import ar.edu.utn.frc.tup.p4.grading.domain.ResultJobMismatchException;


import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Map;

/**
 * Reads a delivered result body into a {@link ResultEnvelope} (HU-3.1-T5): strict UTF-8,
 * exactly one JSON object without duplicate keys nor NUL characters, and a
 * root {@code job_id} string equal to the id of the path. The JSON parsing lives
 * here so the domain record stays free of Jackson.
 */
public final class ResultEnvelopeReader {

    /** Strict reader: no trailing tokens, no duplicate keys. */
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);

    private ResultEnvelopeReader() {
        // Utility class
    }

    /**
     * Fails with an invalid-result exception when the body is not one UTF-8
     * JSON object, or a job-mismatch one when job_id is not the path id string.
     *
     * @param jobId the job id of the request path
     * @param body the raw bytes of the request body
     * @return the validated envelope
     */
    // The parse cause is dropped on purpose: its message quotes the body.
    @SuppressWarnings("PMD.PreserveStackTrace")
    public static ResultEnvelope parse(final long jobId, final byte[] body) {
        final String text = decode(body);
        final JsonNode root;
        try {
            root = MAPPER.readTree(text);
        } catch (JsonProcessingException ex) {
            throw new InvalidAgentResultException("The result is not valid JSON");
        }
        if (root == null || !root.isObject()) {
            throw new InvalidAgentResultException("The result is not a JSON object");
        }
        if (containsNul(root)) {
            throw new InvalidAgentResultException("The result contains a NUL character");
        }
        final JsonNode id = root.get("job_id");
        if (id == null || !id.isTextual() || !Long.toString(jobId).equals(id.textValue())) {
            throw new ResultJobMismatchException("The result job_id does not match the job");
        }
        return new ResultEnvelope(text);
    }

    // PostgreSQL jsonb rejects U+0000 (SQLSTATE 22P05): stored as is, the
    // result would fail the acceptance UPDATE with a 500 and the job would
    // stay RUNNING until the watchdog. Jackson already rejects a raw NUL, so
    // only the escaped form reaches here, in a key or a string value.
    private static boolean containsNul(final JsonNode node) {
        if (node.isTextual()) {
            return node.textValue().indexOf('\u0000') >= 0;
        }
        final Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            final Map.Entry<String, JsonNode> field = fields.next();
            if (field.getKey().indexOf('\u0000') >= 0 || containsNul(field.getValue())) {
                return true;
            }
        }
        if (node.isArray()) {
            for (final JsonNode element : node) {
                if (containsNul(element)) {
                    return true;
                }
            }
        }
        return false;
    }

    // The decoding cause is dropped on purpose: nothing of the body may leak.
    @SuppressWarnings("PMD.PreserveStackTrace")
    private static String decode(final byte[] body) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body))
                    .toString();
        } catch (CharacterCodingException ex) {
            throw new InvalidAgentResultException("The result is not valid UTF-8");
        }
    }
}
