package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.TeacherExecutionSummary;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Duration;
import java.time.Instant;

/**
 * One row of the teacher list; the detail stays available through GET by id.
 * @param executionId public execution identifier
 * @param attemptId attempt of the submission
 * @param status public status, following the same mapping as GET by id
 * @param createdAt persisted enqueue timestamp
 * @param completedAt persisted completion timestamp, omitted while the job is in flight
 * @param durationMs milliseconds between enqueue and completion, omitted while the job is in flight
 * @param errorCause why the job ended in {@code INTERNAL_ERROR}:
 *                   {@code INFRA_FAILED}, {@code TIMED_OUT} or {@code AGENT_ERROR}; omitted otherwise
 * @param regradeCount how many times a teacher asked to grade this execution again; {@code 0} if never
 * @param rerunnable whether the execution can be run again, true only for {@code INTERNAL_ERROR}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TeacherExecutionResponse(@JsonProperty("execution_id") String executionId,
                                       @JsonProperty("attempt_id") String attemptId, String status,
                                       @JsonProperty("created_at") Instant createdAt,
                                       @JsonProperty("completed_at") Instant completedAt,
                                       @JsonProperty("duration_ms") Long durationMs,
                                       @JsonProperty("error_cause") String errorCause,
                                       @JsonProperty("regrade_count") int regradeCount, boolean rerunnable) {

    /**
     * @param row lightweight projection of one normal job
     * @return the row using the public status semantics of GET by id
     */
    public static TeacherExecutionResponse from(final TeacherExecutionSummary row) {
        final GradingJobState state = GradingJobState.valueOf(row.state());
        final ExecutionStatus status = PublicExecutionStatus.of(state, row.agentStatus());
        final boolean failed = status == ExecutionStatus.INTERNAL_ERROR;
        final Long duration = row.completedAt() == null ? null
                : Duration.between(row.createdAt(), row.completedAt()).toMillis();
        return new TeacherExecutionResponse(row.executionId().toString(), row.attemptId(), status.name(),
                row.createdAt(), row.completedAt(), duration, failed ? causeOf(state) : null, row.regradeCount(), failed);
    }

    private static String causeOf(final GradingJobState state) {
        return switch (state) {
            case INFRA_FAILED -> "INFRA_FAILED";
            case TIMED_OUT -> "TIMED_OUT";
            default -> "AGENT_ERROR";
        };
    }
}
