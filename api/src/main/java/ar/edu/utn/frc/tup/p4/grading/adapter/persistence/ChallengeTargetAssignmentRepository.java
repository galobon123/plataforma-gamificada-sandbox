package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Spring Data JPA repository for {@link ChallengeTargetAssignmentEntity}
 * (HU-10.3-T2).
 */
public interface ChallengeTargetAssignmentRepository
        extends JpaRepository<
                ChallengeTargetAssignmentEntity,
                ChallengeTargetAssignmentEntity.ChallengeTargetAssignmentId> {
}
