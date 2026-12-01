package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import java.util.List;
import java.util.Optional;

/**
 * Output port for reading and persisting {@link PipelineTarget} records
 * (HU-10.1-T2).
 */
public interface PipelineTargets {

    /**
     * Lists all registered execution targets ordered by id ascending.
     *
     * @return immutable list of targets ordered by id
     */
    List<PipelineTarget> findAll();

    /**
     * Finds an execution target by its primary key.
     *
     * @param id target identifier
     * @return matching target or empty
     */
    Optional<PipelineTarget> findById(long id);

    /**
     * Finds the target a job was dispatched to (HU-10.2-T2).
     *
     * @param jobId the grading job id
     * @return the job's target or empty when the job is unknown
     */
    Optional<PipelineTarget> findByJobId(long jobId);

    /**
     * Finds an execution target by name, ignoring case.
     *
     * @param name target display name
     * @return matching target or empty
     */
    Optional<PipelineTarget> findByNameIgnoreCase(String name);

    /**
     * Finds the single active default execution target.
     *
     * @return default target or empty
     */
    Optional<PipelineTarget> findDefault();

    /**
     * Persists a new or updated target and flushes the persistence context
     * immediately so database constraint violations surface in the transaction.
     *
     * @param target target to persist
     * @return persisted target with generated id and timestamps
     */
    PipelineTarget save(PipelineTarget target);

    /**
     * Clears {@code is_default = FALSE} on the current default row and flushes,
     * allowing a new default row to be marked within the same transaction.
     */
    void clearDefaultTarget();

    /**
     * Deletes a target by id and flushes immediately so foreign-key violations
     * surface inside the caller's transaction.
     *
     * @param id target identifier
     */
    void deleteById(long id);
}
