package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Builds a suite id to visibility index from a job's grading configuration.
 */
final class SuiteVisibilityIndex {

    /** Default visibility when absent or invalid. */
    static final String DEFAULT_VISIBILITY = "tests";

    /** Set of allowed visibility values matching grading domain rules. */
    static final Set<String> ALLOWED_VISIBILITIES = Set.of("tests", "status", "score");

    /** Reader of the stored configuration JSON. */
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private SuiteVisibilityIndex() {
    }

    /**
     * Resolves the visibility of a suite.
     *
     * @param visibilityById map of suite id to visibility, may be null
     * @param suiteId id of the suite
     * @return the visibility of the suite, tests when it is absent or unknown
     */
    static String visibilityOf(final Map<String, String> visibilityById, final String suiteId) {
        if (visibilityById == null) {
            return DEFAULT_VISIBILITY;
        }
        return visibilityById.getOrDefault(suiteId, DEFAULT_VISIBILITY);
    }

    /**
     * Parses the JSON representation of grading_config into an id-to-visibility map.
     *
     * @param gradingConfigJson JSON content stored in grading_job.grading_config
     * @return unmodifiable map of suite id to visibility; never throws
     */
    static Map<String, String> parse(final String gradingConfigJson) {
        if (gradingConfigJson == null || gradingConfigJson.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            final JsonNode root = MAPPER.readTree(gradingConfigJson);
            if (root == null || !root.has("suites")) {
                return Collections.emptyMap();
            }
            final JsonNode suitesNode = root.get("suites");
            if (!suitesNode.isArray()) {
                return Collections.emptyMap();
            }
            final Map<String, String> result = new LinkedHashMap<>();
            for (final JsonNode suite : suitesNode) {
                final JsonNode idNode = suite.path("id");
                if (!idNode.isTextual() || idNode.asText().isBlank()) {
                    continue;
                }
                final String id = idNode.asText();
                final JsonNode visibilityNode = suite.path("visibility");
                final String visibility = visibilityNode.isTextual()
                        && ALLOWED_VISIBILITIES.contains(visibilityNode.asText())
                        ? visibilityNode.asText() : DEFAULT_VISIBILITY;
                result.put(id, visibility);
            }
            return Collections.unmodifiableMap(result);
        } catch (final JsonProcessingException ex) {
            return Collections.emptyMap();
        }
    }
}
