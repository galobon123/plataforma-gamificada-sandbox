package ar.edu.utn.frc.tup.p4.agent.result;

import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Renders an {@link AgentResult} as the snake_case JSON of the contract (D4).
 */
public final class AgentResultJson {

    /**
     * Library writer: it escapes every string, so no value can break the
     * JSON.
     */
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)
            .build();
    /** Root key that names the job in the POST body (HU-3.1-T5). */
    private static final String JOB_ID = "job_id";

    private AgentResultJson() {
    }

    /**
     * Renders the result.
     *
     * @param result what the agent sends
     * @return the UTF-8 bytes of the JSON
     */
    public static byte[] render(AgentResult result) {
        return MAPPER.writeValueAsBytes(result);
    }

    /**
     * Renders the POST body: the result with the job id at its root.
     *
     * @param jobId  the job of the result route, sent as a string
     * @param result what the agent sends
     * @return the UTF-8 bytes of the JSON
     */
    public static byte[] render(String jobId, AgentResult result) {
        // The api rejects a body whose job_id is not the id of the route.
        ObjectNode fields = MAPPER.valueToTree(result);
        ObjectNode body = MAPPER.createObjectNode().put(JOB_ID, jobId);
        body.setAll(fields);
        return MAPPER.writeValueAsBytes(body);
    }

    /**
     * Counts the bytes the job id adds around the result.
     *
     * @param jobId the job of the result route
     * @return the size of the envelope of the POST body
     */
    public static long envelopeBytes(String jobId) {
        // {"job_id":"42"} is "job_id":"42", inside the body: one byte less.
        return MAPPER.writeValueAsBytes(MAPPER.createObjectNode().put(JOB_ID, jobId)).length - 1L;
    }
}
