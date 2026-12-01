package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionAccepted;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 202 Accepted response for executions (HU-1.1-T3).
 *
 * @param executionId execution identifier
 * @param status technical status: QUEUED on accept, the real state when the
 *               response replays an existing execution (HU-1.1-T4)
 */
public record ExecutionAcceptedResponse(@JsonProperty("execution_id") String executionId,
                                        String status) {

    /**
     * @param accepted the accepted result from execution request
     * @return equivalent HTTP response
     */
    public static ExecutionAcceptedResponse from(final ExecutionAccepted accepted) {
        return new ExecutionAcceptedResponse(
                accepted.executionId(), accepted.status().name());
    }
}
