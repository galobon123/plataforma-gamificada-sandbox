package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;

/**
 * Reads back the {@code grading_job.component_stacks} text (a JSON object, component id to stack id).
 */
final class ComponentStacksJson {

    /** Reader of the column text. */
    private static final ObjectMapper READER = new ObjectMapper();

    private ComponentStacksJson() {
        // Utility class
    }

    /**
     * @param json the column as text, null when the request declared no stacks
     * @return stack id by component id, empty for a NULL column
     * @throws IllegalStateException when the stored text is not a JSON object of strings
     */
    static Map<String, String> parse(final String json) {
        if (json == null) {
            return Map.of();
        }
        try {
            return READER.readValue(json, new TypeReference<>() { });
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("grading_job.component_stacks is unreadable: " + ex.getOriginalMessage(),
                    ex);
        }
    }
}
