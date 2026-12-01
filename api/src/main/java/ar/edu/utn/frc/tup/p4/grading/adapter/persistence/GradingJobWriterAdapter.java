package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.DispatchRecord;
import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobState;
import ar.edu.utn.frc.tup.p4.executions.domain.PublicExecutionStatus;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCloser;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import java.time.Duration;
import java.util.Objects;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes the outcome of a grading job with one guarded UPDATE (HU-2.3-T3).
 * Only the methods that pair the UPDATE with closing the execution are
 * {@code @Transactional}; a lone UPDATE joins the caller's transaction, or
 * the repository query's own when there is none (#466).
 */
@Component
public class GradingJobWriterAdapter implements GradingJobWriter {

    /** Spring Data repository of {@code grading_job}. */
    private final GradingJobRepository repository;

    /** Closes the execution linked to a job given up. */
    private final ExecutionCloser executionCloser;

    /**
     * Creates the adapter.
     *
     * @param jobs Spring Data repository of {@code grading_job}
     * @param closer closes the execution linked to the job
     */
    public GradingJobWriterAdapter(final GradingJobRepository jobs, final ExecutionCloser closer) {
        this.repository = Objects.requireNonNull(jobs, "jobs");
        this.executionCloser = Objects.requireNonNull(closer, "closer");
    }

    /** {@inheritDoc} */
    @Override
    public boolean markDispatched(final GradingJob job, final DispatchRecord record) {
        return repository.markDispatched(job.getJobId(), record.sourceTarball(), record.testsTarball(),
                record.gradingConfigJson(), ComponentToolSnapshotsJson.toJson(record.componentToolSnapshots()),
                record.pipelineTargetId(), record.workflowRunId(), job.getDispatchedAt()) == 1;
    }

    /**
     * INFRA_FAILED and the close of the linked execution in one transaction
     * (issue 196). The execution is touched only when this call won the job.
     */
    @Override
    @Transactional
    public boolean markInfraFailed(final GradingJob job) {
        final String cause = job.getFailureCause() != null ? job.getFailureCause().wireValue() : null;
        final boolean won = repository.markInfraFailed(
                job.getJobId(), job.getCompletedAt(), cause, job.getFailureDetail()) == 1;
        if (won) {
            executionCloser.closeByJob(job.getJobId(), PublicExecutionStatus.of(GradingJobState.INFRA_FAILED, null));
        }
        return won;
    }

    /** {@inheritDoc} */
    @Override
    public boolean incrementRetryCount(final GradingJob job, final Duration wait) {
        return repository.incrementRetryCount(job.getJobId(), wait.toMillis()) == 1;
    }

    /** {@inheritDoc} */
    @Override
    public boolean incrementDispatchRetryCount(final GradingJob job, final Duration wait) {
        return repository.incrementDispatchRetryCount(job.getJobId(), wait.toMillis()) == 1;
    }

    /** {@inheritDoc} */
    @Override
    public boolean parkPending(final GradingJob job, final Duration wait) {
        return repository.parkPendingJob(job.getJobId(), wait.toMillis()) == 1;
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public boolean markInfraFailedFromDispatched(final GradingJob job) {
        final String cause = job.getFailureCause() != null ? job.getFailureCause().wireValue() : null;
        final boolean won = repository.markInfraFailedFromDispatched(
                job.getJobId(), job.getCompletedAt(), cause, job.getFailureDetail()) == 1;
        if (won) {
            executionCloser.closeByJob(job.getJobId(), PublicExecutionStatus.of(GradingJobState.INFRA_FAILED, null));
        }
        return won;
    }

    /** {@inheritDoc} */
    @Override
    public boolean markRedispatchedFromDispatched(final GradingJob job) {
        return repository.redispatchFromDispatched(job.getJobId()) == 1;
    }

    /** {@inheritDoc} */
    @Override
    public boolean markRedispatchedFromPending(final GradingJob job) {
        return repository.redispatchFromPending(job.getJobId()) == 1;
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public boolean markTimedOutFromRunning(final GradingJob job) {
        final String cause = job.getFailureCause() != null ? job.getFailureCause().wireValue() : null;
        final boolean won = repository.markTimedOutFromRunning(job.getJobId(), job.getCompletedAt(), cause) == 1;
        if (won) {
            executionCloser.closeByJob(job.getJobId(), PublicExecutionStatus.of(GradingJobState.TIMED_OUT, null));
        }
        return won;
    }

    /** {@inheritDoc} */
    @Override
    public boolean markRetriedFromRunning(final GradingJob job) {
        return repository.retryFromRunning(job.getJobId()) == 1;
    }
}
