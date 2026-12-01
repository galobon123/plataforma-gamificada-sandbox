package ar.edu.utn.frc.tup.p4.runner.suites;

import java.nio.charset.StandardCharsets;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Renders a {@link SuitesSpec} as the bytes of {@code suites.json}, the
 * document {@link SuitesFile} accepts. The agent calls it so the format
 * lives in one place, next to its reader.
 */
public final class SuitesJsonWriter {

    /** Library that writes the JSON: it escapes every string. */
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private SuitesJsonWriter() {
    }

    /**
     * Renders the suites as compact UTF-8 JSON.
     *
     * @param suites the suites to run, already validated by their records
     * @return the content of {@code suites.json}
     * @throws IllegalArgumentException if a timeout has a fraction of a second
     */
    public static byte[] render(SuitesSpec suites) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("schema", SuitesFile.SCHEMA);
        ArrayNode array = root.putArray("suites");
        for (SuiteSpec suite : suites.suites()) {
            ObjectNode node = array.addObject();
            node.put("id", suite.id());
            suite.classes().forEach(node.putArray("classes")::add);
            ArrayNode methods = node.putArray("methods");
            suite.methods().forEach(methods::add);
            if (suite.timeout().getNano() != 0) {
                throw new IllegalArgumentException("timeout of suite " + Untrusted.quote(suite.id())
                        + " is not a whole number of seconds");
            }
            node.put("timeout_seconds", suite.timeout().toSeconds());
        }
        return MAPPER.writeValueAsString(root).getBytes(StandardCharsets.UTF_8);
    }
}
