package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobRepository;
import ar.edu.utn.frc.tup.p4.grading.domain.StaleClaimException;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCloser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;

/**
 * Application service of the grading job adapter (HU-2.1-T3). It funnels the
 * acceptance through the single atomic UPDATE of
 * {@link GradingJobRepository}: one statement, one winner, and the loser
 * hears {@link StaleClaimException} instead of overwriting the result.
 */
@Service
public class GradingJobService {

    /** Repository carrying the atomic acceptance UPDATE. */
    private final GradingJobRepository gradingJobRepository;

    /** Closes the execution linked to the accepted job. */
    private final ExecutionCloser executionCloser;

    /** Source of the acceptance timestamp. */
    private final Clock clock;

    /**
     * @param repository the repository carrying the atomic UPDATE
     * @param closer closes the execution linked to the job
     * @param jobClock source of the acceptance timestamp
     */
    public GradingJobService(final GradingJobRepository repository,
                             final ExecutionCloser closer,
                             final Clock jobClock) {
        this.gradingJobRepository = repository;
        this.executionCloser = closer;
        this.clock = jobClock;
    }

    /**
     * Accepts the claimed job's result (CA3) when the SQL guard still matches.
     * @param jobId the job being accepted
     * @param claimedRunId the run that claimed the job; must still be the owner
     * @param resultJson normalized result JSON, including the agent status
     * @param scoreEarned points earned by the submission
     * @param scoreMax total points available
     */
    @Transactional
    public void acceptResult(final long jobId,
                             final String claimedRunId,
                             final String resultJson,
                             final BigDecimal scoreEarned,
                             final BigDecimal scoreMax) {
        final int affected = gradingJobRepository.acceptResult(
                jobId, claimedRunId, resultJson, scoreEarned, scoreMax, clock.instant());
        if (affected == 0) {
            throw new StaleClaimException(
                    "Grading job " + jobId + " is not claimed by run " + claimedRunId + " anymore");
        }
        executionCloser.closeByJob(jobId, AgentResultStatus.of(resultJson));
    }

    /**
     * Sends the claimed job back to PENDING for the one automatic retry of an
     * {@code INFRA_ERROR} (issue #555). The execution stays open and nothing is
     * emitted: only the final outcome closes it.
     * @param jobId the job whose delivered result is a retryable {@code INFRA_ERROR}
     * @param claimedRunId the run that claimed the job; must still be the owner
     * @return true when this call requeued the job, false when it was already
     *     retried, is not RUNNING or belongs to another run
     */
    public boolean retryInfraError(final long jobId, final String claimedRunId) {
        return gradingJobRepository.retryInfraError(jobId, claimedRunId) == 1;
    }
}
