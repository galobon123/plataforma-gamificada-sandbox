package ar.edu.utn.frc.tup.p4.executions.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * Lightweight read model of one row of the teacher list; excludes tarballs, config and agent output.
 * @param executionId public identifier
 * @param attemptId attempt of the submission
 * @param state persisted coordinator state
 * @param agentStatus only the status scalar from the agent result
 * @param createdAt enqueue timestamp
 * @param completedAt completion timestamp, when recorded
 * @param regradeCount how many times a teacher asked to grade the execution again
 */
public record TeacherExecutionSummary(UUID executionId, String attemptId, String state, String agentStatus,
                                      Instant createdAt, Instant completedAt, int regradeCount) {
}
