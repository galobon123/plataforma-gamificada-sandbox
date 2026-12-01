package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingMaterialSource;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Optional;

/**
 * Reads the stored tarballs of a job from {@code grading_job} (HU-3.1-T2),
 * one scalar query per column so the other BYTEA is never loaded.
 */
@Component
public class GradingMaterialSourceAdapter implements GradingMaterialSource {

    /** Spring Data repository of jobs. */
    private final GradingJobRepository repository;

    /**
     * @param gradingJobRepository Spring Data repository of jobs
     */
    public GradingMaterialSourceAdapter(final GradingJobRepository gradingJobRepository) {
        this.repository = Objects.requireNonNull(gradingJobRepository, "gradingJobRepository");
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Optional<byte[]> source(final long jobId, final String runId) {
        return repository.findSourceTarball(jobId, runId);
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Optional<byte[]> tests(final long jobId, final String runId) {
        return repository.findTestsTarball(jobId, runId);
    }
}
