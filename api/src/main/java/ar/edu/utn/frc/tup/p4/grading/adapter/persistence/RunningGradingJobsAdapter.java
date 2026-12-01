package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.RunningGradingJobs;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.Objects;

/** Claims stale RUNNING rows of {@code grading_job} (HU-2.4-T2). */
@Component
public final class RunningGradingJobsAdapter implements RunningGradingJobs {

    /** Spring Data repository of {@code grading_job}. */
    private final GradingJobRepository repository;

    /**
     * Creates the adapter.
     *
     * @param jobs Spring Data repository of {@code grading_job}
     */
    public RunningGradingJobsAdapter(final GradingJobRepository jobs) {
        this.repository = Objects.requireNonNull(jobs, "jobs");
    }

    @Override
    public List<GradingJob> fetchStaleRunning(final Instant now, final int marginSeconds, final int limit) {
        return repository.findStaleRunning(now, marginSeconds, limit).stream()
                .map(row -> GradingJob.running(row.getJobId(), row.getExecutionId(), row.getClaimedAt())
                        .withExecutorKind(ExecutorKinds.parse(row.getExecutorKind()))
                        .withInfraRetryCount(row.getInfraRetryCount()))
                .toList();
    }

    @Override
    public List<GradingJob> fetchStaleRunning(final Instant now, final int marginSeconds) {
        return fetchStaleRunning(now, marginSeconds, DEFAULT_BATCH_SIZE);
    }
}
