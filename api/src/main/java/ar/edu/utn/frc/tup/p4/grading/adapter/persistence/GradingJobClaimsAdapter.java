package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.JobClaim;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobClaims;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Claims jobs and reads their claim from {@code grading_job} (HU-3.1-T2).
 */
@Component
public class GradingJobClaimsAdapter implements GradingJobClaims {

    /** Spring Data repository of jobs. */
    private final GradingJobRepository repository;

    /** {@inheritDoc} */
    @Override
    @Transactional
    public <T> T inTransaction(final Supplier<T> work) {
        return work.get();
    }

    /**
     * @param gradingJobRepository Spring Data repository of jobs
     */
    public GradingJobClaimsAdapter(final GradingJobRepository gradingJobRepository) {
        this.repository = Objects.requireNonNull(gradingJobRepository, "gradingJobRepository");
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public boolean claimDispatched(final long jobId, final String runId,
                                   final int runAttempt, final Instant claimedAt,
                                   final Integer runBudgetSec) {
        return repository.claimDispatched(jobId, runId, runAttempt, claimedAt, runBudgetSec) == 1;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public Optional<JobClaim> currentClaim(final long jobId) {
        return repository.findClaim(jobId)
                .map(row -> new JobClaim(row.getState(), row.getClaimedRunId(), row.getWorkflowRunId()));
    }
}
