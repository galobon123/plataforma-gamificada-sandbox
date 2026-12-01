package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionSearchCriteria;
import ar.edu.utn.frc.tup.p4.executions.domain.ExecutionStatus;
import ar.edu.utn.frc.tup.p4.executions.domain.TeacherExecutionPage;
import ar.edu.utn.frc.tup.p4.executions.domain.TeacherExecutionSummary;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionSearch;
import ar.edu.utn.frc.tup.p4.shared.TestsScope;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Persistence adapter of the teacher list of executions, backed by {@code grading_job}.
 * The challenge is filtered exactly like {@link ChallengeStatisticsPersistenceAdapter} does, so
 * {@code idx_grading_job_challenge} (V24) serves the filter and the {@code created_at} range.
 */
@Component
public class ExecutionSearchPersistenceAdapter implements ExecutionSearch {

    /** Agent status scalar of the stored result. */
    private static final String AGENT_STATUS = "result ->> 'status'";

    /** Filters that always apply: the organization, the challenge scope and no dry-runs. */
    private static final String BASE_FILTER = " FROM grading_job WHERE organization_id = ? AND tests_repo = ? "
            + "AND tests_path = ? AND is_dry_run = false";

    /** Page query; the final job id keeps the order total when timestamps tie. */
    private static final String PAGE_SELECT = "SELECT execution_id, attempt_id, state, " + AGENT_STATUS
            + " AS agent_status, created_at, completed_at, regrade_count";

    /** Room for the base filter plus every optional condition. */
    private static final int WHERE_CAPACITY = 512;

    /** Page order, newest first. */
    private static final String PAGE_ORDER = " ORDER BY created_at DESC, job_id DESC LIMIT ? OFFSET ?";

    /** JDBC template executing native SQL queries against grading_job. */
    private final JdbcTemplate jdbcTemplate;

    /**
     * @param template JDBC template
     */
    public ExecutionSearchPersistenceAdapter(final JdbcTemplate template) {
        this.jdbcTemplate = Objects.requireNonNull(template, "template");
    }

    /** {@inheritDoc} */
    @Override
    public TeacherExecutionPage search(final ExecutionSearchCriteria criteria, final int page, final int size,
                                       final UUID organizationId) {
        final StringBuilder where = new StringBuilder(WHERE_CAPACITY).append(BASE_FILTER);
        final List<Object> args = new ArrayList<>(List.of(
                organizationId, TestsScope.normalizeRepo(criteria.testsRepo()), criteria.testsPath()));
        if (criteria.attemptId() != null) {
            where.append(" AND attempt_id = ?");
            args.add(criteria.attemptId());
        }
        if (criteria.from() != null) {
            where.append(" AND created_at >= ?");
            args.add(Timestamp.from(criteria.from()));
        }
        if (criteria.to() != null) {
            where.append(" AND created_at < ?");
            args.add(Timestamp.from(criteria.to()));
        }
        if (criteria.status() != null) {
            where.append(" AND (").append(statusCondition(criteria.status())).append(')');
        }

        final Long total = jdbcTemplate.queryForObject("SELECT count(*)" + where, Long.class, args.toArray());
        final List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(size);
        pageArgs.add((long) page * size);
        final List<TeacherExecutionSummary> items = jdbcTemplate.query(
                PAGE_SELECT + where + PAGE_ORDER,
                (rs, rowNum) -> new TeacherExecutionSummary(
                        rs.getObject("execution_id", UUID.class),
                        rs.getString("attempt_id"),
                        rs.getString("state"),
                        rs.getString("agent_status"),
                        rs.getTimestamp("created_at").toInstant(),
                        instantOf(rs.getTimestamp("completed_at")),
                        rs.getInt("regrade_count")),
                pageArgs.toArray());
        return new TeacherExecutionPage(items, total == null ? 0 : total);
    }

    /**
     * SQL twin of {@code PublicExecutionStatus.of}: the integration test pins both against each other.
     * Without a default branch, a new public status does not compile until it is mapped here.
     * @param status public status to keep
     * @return the SQL condition, using only constants of this class
     */
    private static String statusCondition(final ExecutionStatus status) {
        return switch (status) {
            case QUEUED -> "state IN ('PENDING', 'DISPATCHED')";
            case RUNNING -> "state = 'RUNNING'";
            case COMPLETED -> completedWith("COMPLETED");
            case TIMEOUT -> completedWith("TIMEOUT");
            case MEMORY_LIMIT -> completedWith("OOM");
            case INTERNAL_ERROR -> "state IN ('INFRA_FAILED', 'TIMED_OUT') OR (state = 'COMPLETED' AND COALESCE("
                    + AGENT_STATUS + ", '') NOT IN ('COMPLETED', 'TIMEOUT', 'OOM'))";
        };
    }

    private static Instant instantOf(final Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }

    private static String completedWith(final String agentStatus) {
        return "state = 'COMPLETED' AND " + AGENT_STATUS + " = '" + agentStatus + "'";
    }
}
