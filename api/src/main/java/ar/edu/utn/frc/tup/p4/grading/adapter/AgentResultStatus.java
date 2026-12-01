package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicExecutionStatus;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Set;

/**
 * Translation of the status the agent reported inside a job's result to the
 * public {@link ExecutionStatus} (table E7). It reads the status out of the
 * result JSON and delegates the rule to {@link PublicExecutionStatus#fromAgent},
 * the single copy of the table.
 */
public final class AgentResultStatus {

    /** Reader of the status inside the result JSON. */
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /** Status the agent reports when the infrastructure, not the student code, failed. */
    private static final String INFRA_ERROR = "INFRA_ERROR";

    /**
     * Causes of an {@code INFRA_ERROR} that a second run can fix: the host, the
     * download and the delivery. The other causes (a rejected archive or manifest,
     * a runner that exited non-zero) would fail the same way again.
     */
    private static final Set<String> RETRYABLE_CAUSES = Set.of(
            "runner_unavailable", "download_failed", "result_not_delivered", "run_folder_unavailable",
            "wall_clock_exceeded");

    private AgentResultStatus() {
    }

    /**
     * @param resultJson the result JSON, null when there is none yet
     * @return COMPLETED, TIMEOUT or MEMORY_LIMIT per the agent status;
     *     INTERNAL_ERROR for INFRA_ERROR, an unknown value or no status
     */
    public static ExecutionStatus of(final String resultJson) {
        return PublicExecutionStatus.fromAgent(reportedStatusOf(resultJson));
    }

    /**
     * @param resultJson the result JSON, null when there is none yet
     * @return true when the result is scored: every status that maps to a
     *     public status other than INTERNAL_ERROR
     */
    public static boolean isScored(final String resultJson) {
        return of(resultJson) != ExecutionStatus.INTERNAL_ERROR;
    }

    /**
     * @param resultJson the result JSON, null when there is none yet
     * @return true when the agent reported {@code INFRA_ERROR} with a cause a second
     *     run can fix (issue #555); false for any other status, cause or shape
     */
    public static boolean isRetryableInfraError(final String resultJson) {
        return INFRA_ERROR.equals(reportedStatusOf(resultJson))
                && RETRYABLE_CAUSES.contains(causeCodeOf(resultJson));
    }

    /**
     * @param resultJson the result JSON, null when there is none yet
     * @return the {@code cause.code} the agent reported; empty when none
     */
    public static String causeCodeOf(final String resultJson) {
        if (resultJson == null || resultJson.isBlank()) {
            return "";
        }
        try {
            return MAPPER.readTree(resultJson).path("cause").path("code").asText("");
        } catch (JsonProcessingException ex) {
            return "";
        }
    }

    /**
     * @param resultJson the text delivered as the agent result
     * @return true when it is exactly one JSON object, storable as jsonb
     */
    public static boolean isReadable(final String resultJson) {
        if (resultJson == null || resultJson.isBlank()) {
            return false;
        }
        try {
            return MAPPER.readTree(resultJson).isObject();
        } catch (JsonProcessingException ex) {
            return false;
        }
    }

    /**
     * @param resultJson the result JSON, null when there is none yet
     * @return the status the agent reported; empty when none
     */
    public static String reportedStatusOf(final String resultJson) {
        if (resultJson == null || resultJson.isBlank()) {
            return "";
        }
        try {
            return MAPPER.readTree(resultJson).path("status").asText("");
        } catch (JsonProcessingException ex) {
            return "";
        }
    }
}
