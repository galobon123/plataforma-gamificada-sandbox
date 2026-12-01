package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.FailureCause;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Technical failure information when an execution ends in INTERNAL_ERROR (HU-12.1-T2, HU-12.2-T3 D43).
 * {@code cause} is a fixed text per code: the free-text detail of the agent comes from exception messages
 * and may carry internal hosts or paths, so it never reaches the response.
 *
 * @param code stable snake_case code from a closed list (agent CauseCode plus platform FailureCause)
 * @param cause technical description of the code, for the teacher, not for the student
 * @param retryable whether the error is eligible for regrading or retrying
 */
public record FailureResponse(
        @JsonProperty("code") String code,
        @JsonProperty("cause") String cause,
        @JsonProperty("retryable") boolean retryable) {

    /**
     * Set of agent cause codes that indicate retryable infrastructure issues. Must match the causes the
     * Sandbox retries automatically ({@code AgentResultStatus}), or the response contradicts what it does.
     */
    private static final Set<String> RETRYABLE_AGENT_CAUSES = Set.of(
            "runner_unavailable", "download_failed", "result_not_delivered", "run_folder_unavailable",
            "wall_clock_exceeded");

    /** Technical text of each known code; an unknown code uses the code itself. */
    private static final Map<String, String> DESCRIPTIONS = Map.ofEntries(
            Map.entry("invalid_grading_config", "The grading configuration is invalid."),
            Map.entry("download_failed", "The source or tests archive could not be downloaded."),
            Map.entry("download_rejected", "The source or tests archive download was rejected."),
            Map.entry("not_claimed", "No worker claimed the job before the deadline."),
            Map.entry("run_timed_out", "The run exceeded the CI runner time limit."),
            Map.entry("results_missing", "The runner produced no results file."),
            Map.entry("results_not_regular_file", "The results file is not a regular file."),
            Map.entry("results_too_large", "The results file is over the read limit."),
            Map.entry("results_unreadable", "The results file could not be read."),
            Map.entry("results_invalid", "The results file is not a valid results document."),
            Map.entry("result_too_large", "The scoring data does not fit in the result size limit."),
            Map.entry("invalid_result_limit", "The configured result size limit is below the minimum."),
            Map.entry("runner_failed", "The runner exited with an error."),
            Map.entry("tests_archive_rejected", "The tests archive is corrupt, unsafe or has no tests."),
            Map.entry("source_archive_rejected", "The source archive was refused or could not be extracted."),
            Map.entry("run_folder_unavailable", "The run folder could not be created."),
            Map.entry("runner_unavailable", "The runner container could not be started."),
            Map.entry("result_not_delivered", "The result was built but could not be delivered."),
            Map.entry("manifest_rejected", "The job manifest is invalid, too large or truncated."),
            Map.entry("internal_error", "Unexpected failure of the grading agent."),
            Map.entry("service_runner_unavailable", "The runner image cannot run this kind of web service."),
            Map.entry("service_process_survived", "The web service left processes running after the job."),
            Map.entry("wall_clock_exceeded", "The run exceeded the wall-clock limit of the agent."));

    /**
     * Compact constructor validating non-null code and cause.
     * @param code stable snake_case code
     * @param cause technical description of the code
     * @param retryable whether the error is eligible for regrading or retrying
     */
    public FailureResponse {
        Objects.requireNonNull(code, "code");
        Objects.requireNonNull(cause, "cause");
    }

    /**
     * Resolves the failure response for an execution in INTERNAL_ERROR.
     *
     * @param resultJson agent result JSON, if any
     * @param failureCause recorded infrastructure failure cause, if any
     * @return the failure response or null if none identified
     */
    public static FailureResponse of(final String resultJson, final String failureCause) {
        if (failureCause != null && !failureCause.isBlank()) {
            final Optional<FailureCause> causeOpt = FailureCause.fromWire(failureCause);
            if (causeOpt.isPresent()) {
                final FailureCause cause = causeOpt.get();
                return describe(cause.wireValue(), cause.isRetryable());
            }
            return describe(failureCause, false);
        }
        final AgentResultJson agentResult = AgentResultJson.parse(resultJson);
        final String agentCause = agentResult.causeCode();
        if (!agentCause.isBlank()) {
            return describe(agentCause, RETRYABLE_AGENT_CAUSES.contains(agentCause));
        }
        return null;
    }

    private static FailureResponse describe(final String code, final boolean retryable) {
        return new FailureResponse(code, DESCRIPTIONS.getOrDefault(code, code), retryable);
    }
}
