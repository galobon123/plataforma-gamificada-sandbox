package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshotUnreadableException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Writes and reads back {@code grading_job.component_tool_snapshots} (a JSON object, component id to the catalog
 * data frozen for that component's own stack at dispatch, #725 PR-5b). A component graded under the job's own
 * profile needs no entry: it already reuses the job's own {@code tool_snapshot}.
 */
final class ComponentToolSnapshotsJson {

    /** Reader and writer of the column text, outside Hibernate (native dispatch query). */
    private static final ObjectMapper JSON = new ObjectMapper();

    private ComponentToolSnapshotsJson() {
        // Utility class
    }

    /**
     * @param snapshots catalog data frozen per component id, empty when none needed freezing
     * @return the column text, null for an empty map
     */
    static String toJson(final Map<String, ToolSnapshot> snapshots) {
        if (snapshots.isEmpty()) {
            return null;
        }
        final Map<String, GradingJobEntity.ToolSnapshotJson> byId = new LinkedHashMap<>();
        snapshots.forEach((id, snapshot) -> byId.put(id, GradingJobEntity.ToolSnapshotJson.from(snapshot)));
        try {
            return JSON.writeValueAsString(byId);
        } catch (final JsonProcessingException ex) {
            throw new IllegalStateException("component tool snapshots cannot be written as JSON", ex);
        }
    }

    /**
     * @param json the column as text, null when no component needed freezing
     * @return catalog data frozen per component id, empty for a NULL column
     * @throws ToolSnapshotUnreadableException when the stored text is not a JSON object of valid snapshots
     */
    static Map<String, ToolSnapshot> parse(final String json) {
        if (json == null) {
            return Map.of();
        }
        try {
            final Map<String, GradingJobEntity.ToolSnapshotJson> byId =
                    JSON.readValue(json, new TypeReference<>() { });
            final Map<String, ToolSnapshot> result = new LinkedHashMap<>();
            byId.forEach((id, snapshotJson) -> result.put(id, snapshotJson.toDomain()));
            return result;
        } catch (final JsonProcessingException ex) {
            throw new ToolSnapshotUnreadableException(
                    "grading_job.component_tool_snapshots is unreadable: " + ex.getOriginalMessage(), ex);
        }
    }
}
