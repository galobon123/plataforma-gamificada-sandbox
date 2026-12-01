package ar.edu.utn.frc.tup.p4.shared;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Reads {@code tool_version} out of the text of a {@code grading_job.tool_snapshot}, for the public reads
 * (GET and event). The snapshot is not validated here: a damaged one only means "no version".
 */
public final class ToolVersionReader {

    /** Key of the version inside the snapshot JSON. */
    private static final String KEY = "tool_version";

    /** Thread-safe reader, shared by every call. */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ToolVersionReader() {
    }

    /**
     * @param snapshotJson the snapshot column as text, may be null
     * @return the version, or null when the text is absent, malformed, lacks the key, or the value is not a
     *         non-blank string
     */
    public static String read(final String snapshotJson) {
        if (snapshotJson == null || snapshotJson.isBlank()) {
            return null;
        }
        try {
            final JsonNode version = MAPPER.readTree(snapshotJson).path(KEY);
            return version.isTextual() && !version.asText().isBlank() ? version.asText() : null;
        } catch (final JsonProcessingException ex) {
            return null;
        }
    }
}
