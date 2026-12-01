package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.domain.ChallengeTargetAssignment;
import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeTargetAssignments;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TargetOptions;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Resolves the execution pipeline target
 * for challenge tuples (HU-10.2-T2, HU-10.3-T3).
 */
public final class PipelineTargetResolver {

    /** Port for reading explicit challenge target assignments. */
    private final ChallengeTargetAssignments assignments;

    /** Port for querying pipeline target options and default. */
    private final TargetOptions targetOptions;

    /** Port for finding the target a job was dispatched to (HU-5.6-T8). */
    private final PipelineTargets pipelineTargets;

    /**
     * Creates the target resolver.
     *
     * @param targetAssignments challenge assignments port
     * @param options target options port
     * @param targets port that tells the target a job was dispatched to
     */
    public PipelineTargetResolver(final ChallengeTargetAssignments targetAssignments,
                                  final TargetOptions options, final PipelineTargets targets) {
        this.assignments = Objects.requireNonNull(targetAssignments, "targetAssignments");
        this.targetOptions = Objects.requireNonNull(options, "options");
        this.pipelineTargets = Objects.requireNonNull(targets, "targets");
    }

    /**
     * Resolves the target for a redispatched job (HU-5.6-T8): the first active
     * target whose kind differs from the kind of the target the job was
     * dispatched to, ignoring the challenge assignment and the default.
     *
     * @param jobId the grading job being redispatched
     * @return the first active target of the other kind
     * @throws NoPipelineTargetAvailableException when the previous target is unknown
     *         or no active target of the other kind exists
     */
    public TargetOption resolveOtherKind(final long jobId) {
        final PipelineTarget previous = pipelineTargets.findByJobId(jobId).orElseThrow(
                () -> new NoPipelineTargetAvailableException("Job " + jobId + " has no previous pipeline target"));
        return targetOptions.findActiveOrderedById().stream()
                .filter(option -> option.active() && option.kind() != previous.kind())
                .findFirst()
                .orElseThrow(() -> new NoPipelineTargetAvailableException(
                        "No active pipeline target of a kind other than " + previous.kind()));
    }

    /**
     * Resolves active target for challenge tuple (HU-10.3-T3).
     *
     * @param testsRepo tests repository
     * @param testsPath relative path to tests
     * @param organizationId organization that owns the challenge assignment
     * @return active target option
     */
    public TargetOption resolve(final String testsRepo, final String testsPath, final UUID organizationId) {
        final Optional<ChallengeTargetAssignment> assignment =
                assignments.find(TestsScope.normalizeRepo(testsRepo), testsPath, organizationId);
        if (assignment.isPresent()) {
            final long targetId = assignment.get().pipelineTargetId();
            final Optional<TargetOption> target = targetOptions.findById(targetId);
            if (target.isEmpty() || !target.get().active()) {
                throw new NoPipelineTargetAvailableException(
                        "Assigned pipeline target " + targetId + " is inactive or not found");
            }
            return target.get();
        }
        try {
            final TargetOption defaultTarget = targetOptions.findDefault()
                    .orElseThrow(() -> new NoPipelineTargetAvailableException(
                            "No active default pipeline target is configured"));
            if (!defaultTarget.active()) {
                throw new NoPipelineTargetAvailableException("Default pipeline target is not active or available");
            }
            return defaultTarget;
        } catch (final IllegalStateException ex) {
            throw new NoPipelineTargetAvailableException(
                    "No active default pipeline target is configured: " + ex.getMessage(), ex);
        }
    }

    /**
     * Resolves the target stored when the job is created (HU-10.2-T1);
     * skips the activity check so the job waits PENDING instead of failing.
     *
     * @param testsRepo tests repository
     * @param testsPath relative path to tests
     * @param organizationId organization that owns the challenge assignment
     * @return pipeline target id to persist in grading_job
     */
    public long targetIdAtCreation(final String testsRepo, final String testsPath, final UUID organizationId) {
        final Optional<ChallengeTargetAssignment> assignment =
                assignments.find(TestsScope.normalizeRepo(testsRepo), testsPath, organizationId);
        if (assignment.isPresent()) {
            return assignment.get().pipelineTargetId();
        }
        return targetOptions.findDefault()
                .map(TargetOption::id)
                .orElseThrow(() -> new NoPipelineTargetAvailableException(
                        "No active default pipeline target is configured"));
    }
}
