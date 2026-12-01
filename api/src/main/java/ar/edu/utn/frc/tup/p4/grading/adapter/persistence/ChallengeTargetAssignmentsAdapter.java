package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.ChallengeTargetAssignment;
import ar.edu.utn.frc.tup.p4.grading.domain.port.ChallengeTargetAssignments;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Persistence adapter implementing {@link ChallengeTargetAssignments}
 * (HU-10.3-T2).
 */
@Component
public class ChallengeTargetAssignmentsAdapter implements ChallengeTargetAssignments {

    /** Spring Data repository for challenge target assignments. */
    private final ChallengeTargetAssignmentRepository repository;

    /**
     * Creates the adapter with its backing Spring Data repository.
     *
     * @param assignmentRepository Spring Data repository
     */
    public ChallengeTargetAssignmentsAdapter(
            final ChallengeTargetAssignmentRepository assignmentRepository) {
        this.repository = Objects.requireNonNull(
                assignmentRepository, "assignmentRepository");
    }

    /** Reads the assignment only inside the requested organization.
     * @param testsRepo tests repository
     * @param testsPath path to grading configuration
     * @param organizationId owning organization
     * @return assignment when present
     */
    @Override
    public Optional<ChallengeTargetAssignment> find(final String testsRepo, final String testsPath,
                                                     final UUID organizationId) {
        final ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId id =
                new ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId(
                        organizationId, TestsScope.normalizeRepo(testsRepo), testsPath);
        return repository.findById(id).map(ChallengeTargetAssignmentsAdapter::toDomain);
    }

    /** Writes an assignment inside the requested organization.
     * @param testsRepo tests repository
     * @param testsPath path to grading configuration
     * @param pipelineTargetId target to assign
     * @param assignedBy identity performing the assignment
     * @param organizationId owning organization
     * @return persisted assignment
     */
    @Override
    public ChallengeTargetAssignment upsert(final String testsRepo, final String testsPath,
            final long pipelineTargetId, final String assignedBy, final UUID organizationId) {
        final ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId id =
                new ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId(
                        organizationId, TestsScope.normalizeRepo(testsRepo), testsPath);
        final ChallengeTargetAssignmentEntity entity = repository.findById(id)
                .orElseGet(() -> ChallengeTargetAssignmentEntity.builder()
                        .id(id)
                        .build());
        entity.setPipelineTargetId(pipelineTargetId);
        entity.setAssignedBy(assignedBy);
        entity.setAssignedAt(OffsetDateTime.now());
        return toDomain(repository.saveAndFlush(entity));
    }

    /** Deletes an assignment only inside the requested organization.
     * @param testsRepo tests repository
     * @param testsPath path to grading configuration
     * @param organizationId owning organization
     */
    @Override
    public void delete(final String testsRepo, final String testsPath, final UUID organizationId) {
        final ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId id =
                new ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId(
                        organizationId, TestsScope.normalizeRepo(testsRepo), testsPath);
        repository.deleteById(id);
        repository.flush();
    }

    private static ChallengeTargetAssignment toDomain(
            final ChallengeTargetAssignmentEntity entity) {
        return new ChallengeTargetAssignment(
                entity.getId().getTestsRepo(),
                entity.getId().getTestsPath(),
                entity.getPipelineTargetId(),
                entity.getAssignedBy(),
                entity.getAssignedAt());
    }
}
