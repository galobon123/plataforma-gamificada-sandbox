package ar.edu.utn.frc.tup.p4.executions.domain;

import java.time.Instant;

/**
 * Filters of the teacher list of executions. A challenge is identified by its tests scope.
 * @param testsRepo private tests repository, exact match
 * @param testsPath path of the grading config inside the tests repository, exact match
 * @param status public status to keep, or null for any
 * @param from lower bound of {@code created_at}, inclusive, or null
 * @param to upper bound of {@code created_at}, exclusive, or null
 * @param attemptId exact attempt identifier, or null for any
 */
public record ExecutionSearchCriteria(String testsRepo, String testsPath, ExecutionStatus status,
                                      Instant from, Instant to, String attemptId) {
}
