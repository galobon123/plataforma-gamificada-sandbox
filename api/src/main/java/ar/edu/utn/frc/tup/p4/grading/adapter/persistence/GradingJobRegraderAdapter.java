package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.FailureCause;
import ar.edu.utn.frc.tup.p4.executions.domain.RegradeOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionRegrader;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Re-runs the job of an execution that ended in INTERNAL_ERROR (issue #555). The reset is one guarded
 * statement of {@link GradingJobRepository}; this adapter only tells apart why it matched nothing.
 */
@Component
public class GradingJobRegraderAdapter implements ExecutionRegrader {

    /** Spring Data repository of {@code grading_job}. */
    private final GradingJobRepository repository;

    /**
     * @param jobs Spring Data repository of {@code grading_job}
     */
    public GradingJobRegraderAdapter(final GradingJobRepository jobs) {
        this.repository = Objects.requireNonNull(jobs, "jobs");
    }

    /** {@inheritDoc} */
    @Override
    public RegradeOutcome regrade(final UUID executionId) {
        Objects.requireNonNull(executionId, "executionId");
        if (repository.regradeInternalError(executionId) > 0) {
            return RegradeOutcome.REGRADED;
        }
        if (!repository.existsByExecutionIdAndDryRunFalse(executionId)) {
            return RegradeOutcome.NOT_FOUND;
        }
        final Optional<String> failureCause = repository.findFailureCauseByExecutionId(executionId);
        if (failureCause.isPresent()) {
            final Optional<FailureCause> cause = FailureCause.fromWire(failureCause.get());
            if (cause.isPresent() && !cause.get().isRetryable()) {
                return RegradeOutcome.NOT_REGRADABLE_NON_RETRYABLE;
            }
        }
        return RegradeOutcome.NOT_REGRADABLE;
    }
}
