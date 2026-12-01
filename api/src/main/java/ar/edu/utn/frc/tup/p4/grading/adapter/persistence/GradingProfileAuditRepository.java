package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

/**
 * Spring Data JPA repository for {@link GradingProfileAuditEntity} (#403).
 */
@Repository
public interface GradingProfileAuditRepository extends JpaRepository<GradingProfileAuditEntity, Long> {
}
