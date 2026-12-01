package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestInputs;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingManifestSource;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Optional;

/**
 * Reads the manifest inputs of a job from {@code grading_job} (HU-3.1-T3).
 */
@Component
public class GradingManifestSourceAdapter implements GradingManifestSource {

    /** Spring Data repository of jobs. */
    private final GradingJobRepository repository;

    /**
     * @param gradingJobRepository Spring Data repository of jobs
     */
    public GradingManifestSourceAdapter(final GradingJobRepository gradingJobRepository) {
        this.repository = Objects.requireNonNull(gradingJobRepository, "gradingJobRepository");
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Optional<ManifestInputs> find(final long jobId) {
        return repository.findManifestRow(jobId).map(row -> new ManifestInputs(row.getJobId(), row.getProfileId(),
                row.getTestsPath(), row.getGradingConfig(), row.getRunnerImage(), snapshotOf(row),
                ComponentToolSnapshotsJson.parse(row.getComponentToolSnapshots())));
    }

    // A legacy row has no snapshot; a damaged one throws ToolSnapshotUnreadableException (a job that cannot be graded).
    private static ToolSnapshot snapshotOf(final GradingJobRepository.ManifestRow row) {
        return row.getToolSnapshot() == null ? null : GradingJobEntity.ToolSnapshotJson.parse(row.getToolSnapshot());
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean freezeLegacyTool(final long jobId, final ToolSnapshot snapshot) {
        return repository.freezeLegacyTool(jobId, snapshot.image(), GradingJobEntity.ToolSnapshotJson.toJson(snapshot)) == 1;
    }
}
