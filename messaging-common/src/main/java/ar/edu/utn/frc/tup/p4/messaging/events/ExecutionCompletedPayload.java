package ar.edu.utn.frc.tup.p4.messaging.events;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Kafka payload of EXECUTION_COMPLETED in snake_case (issue 273).
 *
 * @param correlation who and what ran; flat on the wire
 * @param runNumber    optional run that closed: 0 the original, N the N-th re-run (HU-12.2-T3)
 * @param outcome      optional GRADED, NOT_APPLICABLE or ERROR (HU-12.2-T3)
 * @param status       terminal state of the run
 * @param failureCause optional failure cause code when status is INTERNAL_ERROR
 * @param run          optional run metadata; flat on the wire
 * @param grading      optional repo + sha result; flat on the wire
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ExecutionCompletedPayload(
        @JsonUnwrapped Correlation correlation,
        @JsonProperty("run_number") Integer runNumber,
        @JsonProperty("outcome") String outcome,
        @JsonProperty("status") String status,
        @JsonProperty("failure_cause") String failureCause,
        @JsonUnwrapped Run run,
        @JsonUnwrapped Grading grading) {

    /**
     * Builds the wire payload from the data stored in the outbox row.
     *
     * @param data validated data read from the outbox row
     * @return the payload with snake_case keys
     */
    public static ExecutionCompletedPayload from(final ExecutionCompletedData data) {
        Objects.requireNonNull(data, "data");
        return new ExecutionCompletedPayload(
                new Correlation(data.executionId(), data.idempotencyKey(),
                        data.studentId(), data.courseId(), data.organizationId()),
                data.runNumber(),
                data.outcome(),
                data.status(),
                data.failureCause(),
                runOf(data),
                gradingOf(data));
    }

    private static Run runOf(final ExecutionCompletedData data) {
        if (data.profileId() == null && data.finishedAt() == null
                && data.runnerImageDigest() == null && data.executorKind() == null
                && data.toolVersion() == null) {
            return null;
        }
        return new Run(data.profileId(), data.finishedAt(), data.runnerImageDigest(), data.executorKind(),
                data.toolVersion());
    }

    private static Grading gradingOf(final ExecutionCompletedData data) {
        if (data.attemptId() == null) {
            return null;
        }
        final ExecutionCompletedData.Score stored = data.score();
        final Score score = stored == null ? null : new Score(stored.earned(), stored.max());
        return new Grading(data.attemptId(), data.sha(), score);
    }

    /**
     * Identifies the run and its owner.
     *
     * @param executionId    run id, also the Kafka key
     * @param idempotencyKey key of the original submission
     * @param studentId      student that owns the submission
     * @param courseId       course of the submission
     * @param organizationId organization that owns the execution
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Correlation(
            @JsonProperty("execution_id") String executionId,
            @JsonProperty("idempotency_key") String idempotencyKey,
            @JsonProperty("student_id") String studentId,
            @JsonProperty("course_id") String courseId,
            @JsonProperty("organization_id") String organizationId) {
    }

    /**
     * Optional metadata of the run.
     *
     * @param profileId         execution profile used
     * @param finishedAt        UTC end time, ISO-8601
     * @param runnerImageDigest runner image pinned by SHA-256 digest
     * @param executorKind      CI executor kind that processed the run
     * @param toolVersion       version of the tool image the run used, frozen at accept (HU-12.3-T2)
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Run(
            @JsonProperty("profile_id") String profileId,
            @JsonProperty("finished_at") String finishedAt,
            @JsonProperty("runner_image_digest") String runnerImageDigest,
            @JsonProperty("executor_kind") String executorKind,
            @JsonProperty("tool_version") String toolVersion) {

        /**
         * Convenience constructor without runner metadata.
         *
         * @param profile  execution profile used
         * @param finished UTC end time, ISO-8601
         */
        public Run(final String profile, final String finished) {
            this(profile, finished, null, null, null);
        }

        /**
         * Convenience constructor without tool version for backward compatibility.
         *
         * @param profile  execution profile used
         * @param finished UTC end time, ISO-8601
         * @param digest   runner image with digest
         * @param kind     executor kind
         */
        public Run(final String profile, final String finished,
                   final String digest, final String kind) {
            this(profile, finished, digest, kind, null);
        }
    }

    /**
     * Optional repo + sha result; attempt and sha go together.
     *
     * @param attemptId attempt the grading belongs to
     * @param sha       graded commit of the student code
     * @param score     test score; absent after an infra failure
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Grading(
            @JsonProperty("attempt_id") String attemptId,
            @JsonProperty("sha") String sha,
            @JsonProperty("score") Score score) {
    }

    /**
     * Test score, nested object on the wire.
     *
     * @param earned points obtained
     * @param max    points possible
     */
    public record Score(
            @JsonProperty("earned") BigDecimal earned,
            @JsonProperty("max") BigDecimal max) {
    }
}
