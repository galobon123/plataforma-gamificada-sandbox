package ar.edu.utn.frc.tup.p4.executions.domain;

/**
 * Successful outcome of POST to the executions endpoint.
 *
 * @param executionId execution identifier
 * @param status technical status: QUEUED when created, the real state on
 *               replay of an existing execution (HU-1.1-T4)
 */
public record ExecutionAccepted(String executionId, ExecutionStatus status) {
}
