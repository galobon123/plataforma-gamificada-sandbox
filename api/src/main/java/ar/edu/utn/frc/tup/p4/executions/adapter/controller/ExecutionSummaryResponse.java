package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobSummary;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicExecutionStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

/**
 * Public summary for the attempt list; detail remains available through GET by id.
 * @param executionId public execution identifier
 * @param status public status, following the same mapping as GET by id
 * @param score persisted points, omitted before result acceptance
 * @param createdAt persisted enqueue timestamp, including queued jobs
 * @param completedAt persisted completion timestamp when available
 * @param sourceSha evaluated commit
 * @param profileId evaluated profile
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ExecutionSummaryResponse(@JsonProperty("execution_id") String executionId, String status,
                                       ScoreResponse score, @JsonProperty("created_at") Instant createdAt,
                                       @JsonProperty("completed_at") Instant completedAt,
                                       @JsonProperty("source_sha") String sourceSha,
                                       @JsonProperty("profile_id") String profileId) {

    /**
     * @param job lightweight projection of one normal job
     * @return summary using the public state and score semantics of GET by id
     */
    public static ExecutionSummaryResponse from(final GradingJobSummary job) {
        final GradingJobState state = GradingJobState.valueOf(job.state());
        return new ExecutionSummaryResponse(job.executionId().toString(),
                PublicExecutionStatus.of(state, job.agentStatus()).name(),
                state == GradingJobState.COMPLETED ? ScoreResponse.of(job.scoreEarned(), job.scoreMax()) : null,
                job.createdAt(), job.completedAt(), job.sourceSha(), job.profileId());
    }
}
