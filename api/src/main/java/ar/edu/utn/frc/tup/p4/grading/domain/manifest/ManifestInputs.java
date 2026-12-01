package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import java.util.Map;

/**
 * The columns of one {@code grading_job} the manifest needs.
 *
 * @param jobId {@code grading_job.job_id}
 * @param profileId {@code grading_job.profile_id}
 * @param testsPath {@code grading_job.tests_path}, as stored
 * @param gradingConfigJson {@code grading_job.grading_config} as JSON text, or null when absent
 * @param runnerImage {@code grading_job.runner_image} pinned runner image, or null when not yet assigned
 * @param toolSnapshot {@code grading_job.tool_snapshot} frozen at accept, or null for a legacy row
 * @param componentToolSnapshots catalog data frozen per component at dispatch (#725 PR-5b), empty for a v1/v2
 *                               job or a component with no stack of its own
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record ManifestInputs(long jobId, String profileId, String testsPath, String gradingConfigJson,
                             String runnerImage, ToolSnapshot toolSnapshot,
                             Map<String, ToolSnapshot> componentToolSnapshots) {

    /**
     * Compact constructor ensuring componentToolSnapshots is not null and unmodifiable.
     */
    public ManifestInputs {
        componentToolSnapshots = componentToolSnapshots == null ? Map.of() : Map.copyOf(componentToolSnapshots);
    }

    /**
     * Constructor of a row without frozen tool snapshot.
     *
     * @param theJobId {@code grading_job.job_id}
     * @param theProfileId {@code grading_job.profile_id}
     * @param theTestsPath {@code grading_job.tests_path}
     * @param theGradingConfigJson {@code grading_job.grading_config}
     * @param theRunnerImage {@code grading_job.runner_image}
     */
    public ManifestInputs(final long theJobId, final String theProfileId, final String theTestsPath,
                          final String theGradingConfigJson, final String theRunnerImage) {
        this(theJobId, theProfileId, theTestsPath, theGradingConfigJson, theRunnerImage, null, Map.of());
    }

    /**
     * Backward-compatible constructor without runnerImage.
     *
     * @param theJobId {@code grading_job.job_id}
     * @param theProfileId {@code grading_job.profile_id}
     * @param theTestsPath {@code grading_job.tests_path}
     * @param theGradingConfigJson {@code grading_job.grading_config}
     */
    public ManifestInputs(final long theJobId, final String theProfileId, final String theTestsPath,
                          final String theGradingConfigJson) {
        this(theJobId, theProfileId, theTestsPath, theGradingConfigJson, null, null, Map.of());
    }

    /**
     * Backward-compatible constructor with toolSnapshot but without componentToolSnapshots.
     *
     * @param theJobId {@code grading_job.job_id}
     * @param theProfileId {@code grading_job.profile_id}
     * @param theTestsPath {@code grading_job.tests_path}
     * @param theGradingConfigJson {@code grading_job.grading_config}
     * @param theRunnerImage {@code grading_job.runner_image}
     * @param theToolSnapshot {@code grading_job.tool_snapshot}
     */
    public ManifestInputs(final long theJobId, final String theProfileId, final String theTestsPath,
                          final String theGradingConfigJson, final String theRunnerImage,
                          final ToolSnapshot theToolSnapshot) {
        this(theJobId, theProfileId, theTestsPath, theGradingConfigJson, theRunnerImage, theToolSnapshot, Map.of());
    }
}
