package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCloser;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

/**
 * Cierra la ejecución de un job y registra su evento en el outbox.
 * Un dry-run nunca cierra una ejecución ni publica en el outbox.
 */
@Component
public class ExecutionCloserAdapter implements ExecutionCloser {

    /** SQL statement to close executions in QUEUED or RUNNING state. */
    private static final String UPDATE_EXECUTION_STATUS_SQL =
            "UPDATE executions SET status = ?, updated_at = now() "
                    + "WHERE id = (SELECT execution_id FROM grading_job WHERE job_id = ?) "
                    + "AND status IN ('QUEUED', 'RUNNING')";

    /** SQL statement to tell whether a job is a dry-run. */
    private static final String SELECT_IS_DRY_RUN_SQL = "SELECT is_dry_run FROM grading_job WHERE job_id = ?";

    /** JDBC template for executing native SQL. */
    private final JdbcTemplate jdbcTemplate;

    /** Outbox publisher for terminal execution events. */
    private final ExecutionCompletedOutboxPublisher outboxPublisher;

    /**
     * @param template JDBC template for queries
     * @param publisher publisher for ExecutionCompleted events
     */
    public ExecutionCloserAdapter(final JdbcTemplate template,
                                  final ExecutionCompletedOutboxPublisher publisher) {
        this.jdbcTemplate = Objects.requireNonNull(template, "template cannot be null");
        this.outboxPublisher = Objects.requireNonNull(publisher, "publisher cannot be null");
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public int closeByJob(final long jobId, final ExecutionStatus status) {
        if (isDryRun(jobId)) {
            return 0;
        }
        final int affected = jdbcTemplate.update(UPDATE_EXECUTION_STATUS_SQL, status.name(), jobId);
        outboxPublisher.publishIfClosed(jobId, status.name(), affected);
        return affected;
    }

    private boolean isDryRun(final long jobId) {
        try {
            return Boolean.TRUE.equals(jdbcTemplate.queryForObject(SELECT_IS_DRY_RUN_SQL, Boolean.class, jobId));
        } catch (EmptyResultDataAccessException e) {
            return false;
        }
    }
}
