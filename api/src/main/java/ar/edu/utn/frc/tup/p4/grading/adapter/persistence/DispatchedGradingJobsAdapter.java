package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchedGradingJobs;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/**
 * Reads stale DISPATCHED rows of {@code grading_job} (HU-2.4-T1), without
 * locking them: the guarded UPDATE decides the winner (#463).
 */
@Component
public final class DispatchedGradingJobsAdapter implements DispatchedGradingJobs {

    /** Spring Data repository of {@code grading_job}. */
    private final GradingJobRepository repository;

    /**
     * Creates the adapter.
     *
     * @param jobs Spring Data repository of {@code grading_job}
     */
    public DispatchedGradingJobsAdapter(final GradingJobRepository jobs) {
        this.repository = Objects.requireNonNull(jobs, "jobs");
    }

    @Override
    public List<GradingJob> fetchStaleDispatched(final Instant threshold, final int batchSize) {
        return repository.findStaleDispatched(threshold, batchSize).stream()
                .map(row -> GradingJob.dispatched(row.getJobId(), row.getExecutionId(), row.getDispatchedAt())
                        .withExecutorKind(ExecutorKinds.parse(row.getExecutorKind()))
                        .withRedispatchCount(row.getRedispatchCount()))
                .toList();
    }
}
