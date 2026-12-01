package ar.edu.utn.frc.tup.p4.grading.domain.port;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;

import java.util.Optional;

/**
 * Reads and records what the manifest of one grading job needs
 * (HU-3.1-T3, Issue #396).
 */
public interface GradingManifestSource {

    /**
     * @param jobId {@code grading_job.job_id}
     * @return the job's manifest inputs, or empty when no job has that id
     */
    Optional<ManifestInputs> find(long jobId);

    /**
     * Freezes the catalog data of a legacy job at its first claim (Issue #396, HU-12.3-T2): the image and the
     * whole snapshot together, only while the job has neither.
     *
     * @param jobId {@code grading_job.job_id}
     * @param snapshot what the live catalog gave for this job's profile; its image is the runner image
     * @return true when this call froze the job, false when it was already frozen (a racing claim won)
     */
    default boolean freezeLegacyTool(final long jobId, final ToolSnapshot snapshot) {
        // Default for test doubles and lambdas: nothing to persist, nothing lost.
        return true;
    }
}
