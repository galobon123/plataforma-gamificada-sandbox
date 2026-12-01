package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Spring Data JPA repository for {@link PipelineTargetEntity}
 * (HU-10.1-T1, HU-10.1-T2).
 */
public interface PipelineTargetJpaRepository extends JpaRepository<PipelineTargetEntity, Long> {

    /**
     * Returns all execution targets ordered by primary key ascending.
     *
     * @return targets ordered by id
     */
    List<PipelineTargetEntity> findAllByOrderByIdAsc();

    /**
     * Finds a target by display name ignoring case.
     *
     * @param name target display name
     * @return matching entity or empty
     */
    Optional<PipelineTargetEntity> findByNameIgnoreCase(String name);

    /**
     * Finds the target a grading job points at (HU-10.2-T2).
     *
     * @param jobId the grading job id
     * @return the job's target or empty when the job is unknown
     */
    @Query("SELECT t FROM PipelineTargetEntity t, GradingJobEntity j "
            + "WHERE j.jobId = :jobId AND t.id = j.pipelineTargetId")
    Optional<PipelineTargetEntity> findByJobId(@Param("jobId") long jobId);

    /**
     * Finds the current default target.
     *
     * @return default entity or empty
     */
    Optional<PipelineTargetEntity> findByDefaultTargetTrue();

    /**
     * Returns the active targets ordered by primary key ascending.
     *
     * @return active targets ordered by id
     */
    List<PipelineTargetEntity> findByActiveTrueOrderByIdAsc();

    /**
     * Finds the current default target when it is active.
     *
     * @return active default entity or empty
     */
    Optional<PipelineTargetEntity> findByDefaultTargetTrueAndActiveTrue();

    /**
     * Clears the {@code is_default} flag on any currently default target row.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("UPDATE PipelineTargetEntity t SET t.defaultTarget = false WHERE t.defaultTarget = true")
    void clearDefaultTarget();
}
