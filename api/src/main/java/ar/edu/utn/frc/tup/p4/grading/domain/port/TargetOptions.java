package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import java.util.List;
import java.util.Optional;

/**
 * Read port for pipeline target options used when resolving challenge target
 * assignments (HU-10.3-T2).
 */
public interface TargetOptions {

    /**
     * Returns all active pipeline targets ordered by ascending {@code id}.
     *
     * @return active targets ordered by {@code id}
     */
    List<TargetOption> findActiveOrderedById();

    /**
     * Looks up a pipeline target option by {@code id} regardless of state.
     *
     * @param id target identifier
     * @return the target option if found, or empty
     */
    Optional<TargetOption> findById(long id);

    /**
     * Returns the current active default pipeline target option.
     *
     * <p>Mirrors {@link PipelineTargets#findDefault()}: the absence of an
     * active default is a normal, expected state represented as an empty
     * {@link Optional}, never as a thrown exception.</p>
     *
     * @return the active default target option, or empty when none is configured
     */
    Optional<TargetOption> findDefault();
}
