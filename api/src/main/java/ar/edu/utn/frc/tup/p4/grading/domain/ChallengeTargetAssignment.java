package ar.edu.utn.frc.tup.p4.grading.domain;

import java.time.OffsetDateTime;

/**
 * Domain representation of a pipeline target assigned to a challenge tuple.
 * @param testsRepo repository of the private tests in {@code owner/repo} format
 * @param testsPath relative path to {@code grading.yml} inside the tests repo
 * @param pipelineTargetId identifier of the assigned pipeline target
 * @param assignedBy identifier of the user who assigned the target, or null
 * @param assignedAt timestamp when the assignment was created or updated
 */
public record ChallengeTargetAssignment(
        String testsRepo,
        String testsPath,
        long pipelineTargetId,
        String assignedBy,
        OffsetDateTime assignedAt) {
}
