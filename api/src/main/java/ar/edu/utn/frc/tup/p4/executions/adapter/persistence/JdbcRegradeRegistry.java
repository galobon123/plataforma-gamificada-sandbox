package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.port.RegradeRegistry;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Idempotency keys of the re-runs, kept in {@code execution_regrade} (V38, issue #555).
 */
@Component
public class JdbcRegradeRegistry implements RegradeRegistry {

    /** Transaction-scoped lock on the key, namespaced so it cannot collide with other advisory locks. */
    private static final String LOCK_SQL = "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))";

    /** Execution the key was used for. */
    private static final String SELECT_SQL = "SELECT execution_id FROM execution_regrade WHERE idempotency_key = ?";

    /** Records the key once; the lock above already serializes the callers. */
    private static final String INSERT_SQL =
            "INSERT INTO execution_regrade (idempotency_key, execution_id, requested_by) VALUES (?, ?, ?)";

    /** Prefix of the lock key. */
    private static final String LOCK_PREFIX = "regrade:";

    /** JDBC template for native SQL. */
    private final JdbcTemplate jdbcTemplate;

    /**
     * @param template JDBC template
     */
    public JdbcRegradeRegistry(final JdbcTemplate template) {
        this.jdbcTemplate = Objects.requireNonNull(template, "template");
    }

    /** {@inheritDoc} */
    @Override
    public void lock(final String idempotencyKey) {
        jdbcTemplate.queryForList(LOCK_SQL, LOCK_PREFIX + idempotencyKey);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<UUID> executionOf(final String idempotencyKey) {
        try {
            return Optional.ofNullable(jdbcTemplate.queryForObject(SELECT_SQL, UUID.class, idempotencyKey));
        } catch (EmptyResultDataAccessException ex) {
            return Optional.empty();
        }
    }

    /** {@inheritDoc} */
    @Override
    public void record(final String idempotencyKey, final UUID executionId, final String requestedBy) {
        jdbcTemplate.update(INSERT_SQL, idempotencyKey, executionId, requestedBy);
    }
}
