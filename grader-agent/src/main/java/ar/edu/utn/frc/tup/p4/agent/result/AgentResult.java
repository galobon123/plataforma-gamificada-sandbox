package ar.edu.utn.frc.tup.p4.agent.result;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.util.Map;
import java.util.Objects;

/**
 * Body the agent sends to the grading module; null parts are left out.
 *
 * @param schemaVersion 2 for the result of a schema-version 2 manifest; absent (version 1) otherwise
 * @param status        how the job ended
 * @param cause         only for {@code INFRA_ERROR}
 * @param scoring       only for {@code COMPLETED}; flat on the wire
 * @param evidence      runner output; absent only for invalid_result_limit
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AgentResult(Integer schemaVersion, JobStatus status, Cause cause,
                          @JsonUnwrapped NormalizedResult scoring, Evidence evidence) {

    /** Result version of a composition job; the API reads its suites strictly against the plan. */
    private static final int COMPOSITION_VERSION = 2;

    /** The status is required. */
    public AgentResult {
        Objects.requireNonNull(status, "status");
    }

    /**
     * A schema-version 1 result.
     *
     * @param ended  how the job ended
     * @param why    only for {@code INFRA_ERROR}
     * @param scored only for {@code COMPLETED}
     * @param output runner output
     */
    public AgentResult(JobStatus ended, Cause why, NormalizedResult scored, Evidence output) {
        this(null, ended, why, scored, output);
    }

    /**
     * A job the runner finished: carries everything that scores.
     *
     * @param normalized compilation, suites and tests
     * @param evidence   runner output
     * @return the result
     */
    public static AgentResult completed(NormalizedResult normalized, Evidence evidence) {
        return new AgentResult(JobStatus.COMPLETED, null, Objects.requireNonNull(normalized, "normalized"), evidence);
    }

    /**
     * A job stopped at the total time limit.
     *
     * @param evidence runner output
     * @return the result
     */
    public static AgentResult timeout(Evidence evidence) {
        return new AgentResult(JobStatus.TIMEOUT, null, null, evidence);
    }

    /**
     * A job killed by the memory limit.
     *
     * @param evidence runner output
     * @return the result
     */
    public static AgentResult oom(Evidence evidence) {
        return new AgentResult(JobStatus.OOM, null, null, evidence);
    }

    /**
     * A job that failed on our side: never a zero grade.
     *
     * @param cause    why
     * @param evidence runner output, or null for {@code invalid_result_limit}
     * @return the result
     */
    public static AgentResult infraError(Cause cause, Evidence evidence) {
        return new AgentResult(JobStatus.INFRA_ERROR, Objects.requireNonNull(cause, "cause"), null, evidence);
    }

    /**
     * The same result with other evidence, used to fit the cap.
     *
     * @param replacement the new evidence
     * @return a copy with that evidence
     */
    public AgentResult withEvidence(Evidence replacement) {
        return new AgentResult(schemaVersion, status, cause, scoring, replacement);
    }

    /**
     * The result of a schema-version 2 manifest: {@code schema_version: 2} and every suite tagged with the
     * component the manifest gave it. A version 1 manifest (no suite components) keeps the result unchanged.
     *
     * @param suiteComponents suite id to component id, empty for a version 1 manifest
     * @return the result in the version the manifest asked for
     */
    public AgentResult forComposition(Map<String, String> suiteComponents) {
        if (suiteComponents.isEmpty()) {
            return this;
        }
        return new AgentResult(COMPOSITION_VERSION, status, cause,
                scoring == null ? null : scoring.withComponents(suiteComponents), evidence);
    }
}
