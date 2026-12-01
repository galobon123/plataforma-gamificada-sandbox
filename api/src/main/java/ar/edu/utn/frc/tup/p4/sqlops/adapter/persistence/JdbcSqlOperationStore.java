package ar.edu.utn.frc.tup.p4.sqlops.adapter.persistence;

import ar.edu.utn.frc.tup.p4.sqlcontract.SqlJson;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationResult;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlReportGuard;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlOperationException;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlOperationStore;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlWorkRecord;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.Set;
import java.util.ArrayList;
import java.util.Collections;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Durable queue with globally bounded admission, compare-and-set claims and fenced completion. */
@Repository
public class JdbcSqlOperationStore implements SqlOperationStore {
    /** Queue database; these statements contain no exercise SQL. */
    private final JdbcTemplate jdbc;
    /** Admission transaction, independent of worker execution. */
    private final TransactionTemplate transactions;

    /** Creates the persistence adapter.
     * @param database Sandbox persistence
     * @param manager transaction manager
     */
    public JdbcSqlOperationStore(JdbcTemplate database, PlatformTransactionManager manager) {
        jdbc = database;
        transactions = new TransactionTemplate(manager);
    }

    /** {@inheritDoc} */
    @Override
    public SqlWorkRecord admit(String owner, SqlOperationInput input, String image, int capacity) {
        return transactions.execute(status -> {
            jdbc.queryForObject("SELECT capacity_key FROM sql_operation_capacity WHERE capacity_key = 1 FOR UPDATE", Integer.class);
            Optional<SqlWorkRecord> existing = find(input.operationId());
            String json = SqlJson.MAPPER.writeValueAsString(input);
            if (existing.isPresent()) {
                SqlWorkRecord work = existing.orElseThrow();
                if (!owner.equals(work.owner())) {
                    throw new SqlOperationException(SqlOperationException.Code.NOT_FOUND);
                }
                if (!SqlJson.digest(json).equals(jdbc.queryForObject(
                        "SELECT request_hash FROM sql_operation WHERE id = ?", String.class, input.operationId()))) {
                    throw new SqlOperationException(SqlOperationException.Code.CONFLICT);
                }
                return work;
            }
            Integer outstanding = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sql_operation WHERE state IN ('QUEUED','RUNNING')", Integer.class);
            if (outstanding != null && outstanding >= capacity) {
                throw new SqlOperationException(SqlOperationException.Code.CAPACITY);
            }
            Timestamp now = Timestamp.from(Instant.now());
            jdbc.update("INSERT INTO sql_operation (id, owner_id, context_id, purpose, request_hash, request_json,"
                            + " runner_image, state, attempts,"
                            + " created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'QUEUED', 0, ?, ?)",
                    input.operationId(), owner, input.contextId(), input.operation().name(), SqlJson.digest(json), json, image, now, now);
            return find(input.operationId()).orElseThrow();
        });
    }

    /** {@inheritDoc} */
    @Override
    public Optional<SqlWorkRecord> find(UUID id) {
        return jdbc.query("SELECT * FROM sql_operation WHERE id = ?", (row, index) -> read(row), id).stream().findFirst();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<SqlWorkRecord> claim(UUID lease, Instant expiresAt, String image, Set<UUID> excluded) {
        List<Object> parameters = new ArrayList<>();
        parameters.add(image);
        parameters.addAll(excluded);
        String exclusion = excluded.isEmpty() ? "" : " AND id NOT IN ("
                + String.join(",", Collections.nCopies(excluded.size(), "?")) + ")";
        // SKIP LOCKED: a claimer that loses a race takes the next queued row instead of idling.
        return transactions.execute(status -> {
            List<UUID> ids = jdbc.query("SELECT id FROM sql_operation WHERE state = 'QUEUED' AND runner_image = ?"
                            + exclusion + " ORDER BY created_at LIMIT 1 FOR UPDATE SKIP LOCKED",
                    (row, index) -> UUID.fromString(row.getString(1)), parameters.toArray());
            if (ids.isEmpty()) {
                return Optional.<SqlWorkRecord>empty();
            }
            UUID id = ids.getFirst();
            jdbc.update("UPDATE sql_operation SET state = 'RUNNING', lease_id = ?, lease_expires_at = ?,"
                            + " attempts = attempts + 1, updated_at = ? WHERE id = ?",
                    lease, Timestamp.from(expiresAt), Timestamp.from(Instant.now()), id);
            return find(id);
        });
    }

    /** {@inheritDoc} */
    @Override
    public boolean holds(UUID id, UUID lease) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM sql_operation WHERE id = ? AND state = 'RUNNING'"
                + " AND lease_id = ?", Integer.class, id, lease);
        return count != null && count > 0;
    }

    /** {@inheritDoc} */
    @Override
    public boolean complete(UUID id, UUID lease, SqlOperationResult result) {
        Optional<SqlWorkRecord> current = find(id);
        if (current.isEmpty() || current.orElseThrow().state() != SqlWorkRecord.State.RUNNING
                || !lease.equals(current.orElseThrow().lease())) {
            return false;
        }
        SqlReportGuard.requireValid(current.orElseThrow().input(), result);
        return jdbc.update("UPDATE sql_operation SET state = 'COMPLETED', result_json = ?, lease_id = NULL,"
                        + " lease_expires_at = NULL, updated_at = ? WHERE id = ? AND state = 'RUNNING' AND lease_id = ?",
                SqlJson.MAPPER.writeValueAsString(result), Timestamp.from(Instant.now()), id, lease) == 1;
    }

    /** {@inheritDoc} */
    @Override
    public void fail(UUID id, UUID lease, int maxAttempts) {
        jdbc.update("UPDATE sql_operation SET state = CASE WHEN attempts < ? THEN 'QUEUED' ELSE 'FAILED' END,"
                        + " lease_id = NULL, lease_expires_at = NULL, updated_at = ?"
                        + " WHERE id = ? AND state = 'RUNNING' AND lease_id = ?",
                maxAttempts, Timestamp.from(Instant.now()), id, lease);
    }

    /** {@inheritDoc} */
    @Override
    public void release(UUID id, UUID lease) {
        jdbc.update("UPDATE sql_operation SET state = 'QUEUED', attempts = GREATEST(attempts - 1, 0),"
                        + " lease_id = NULL, lease_expires_at = NULL, updated_at = ?"
                        + " WHERE id = ? AND state = 'RUNNING' AND lease_id = ?",
                Timestamp.from(Instant.now()), id, lease);
    }

    /** {@inheritDoc} */
    @Override
    public void cancel(UUID id) {
        jdbc.update("UPDATE sql_operation SET state = 'CANCELLED', lease_id = NULL, lease_expires_at = NULL,"
                        + " updated_at = ? WHERE id = ? AND state IN ('QUEUED','RUNNING')",
                Timestamp.from(Instant.now()), id);
    }

    /** {@inheritDoc} */
    @Override
    public void cancelVisible(String owner, String context) {
        jdbc.update("UPDATE sql_operation SET state = 'CANCELLED', lease_id = NULL, lease_expires_at = NULL,"
                        + " updated_at = ? WHERE owner_id = ? AND context_id = ? AND purpose = 'PREVIEW'"
                        + " AND state IN ('QUEUED','RUNNING')", Timestamp.from(Instant.now()), owner, context);
    }

    /** {@inheritDoc} */
    @Override
    public void retry(UUID id, int capacity) {
        transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT capacity_key FROM sql_operation_capacity WHERE capacity_key = 1 FOR UPDATE", Integer.class);
            Optional<SqlWorkRecord> current = find(id);
            if (current.isEmpty() || !List.of(SqlWorkRecord.State.FAILED, SqlWorkRecord.State.CANCELLED)
                    .contains(current.orElseThrow().state())) {
                return;
            }
            Integer outstanding = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM sql_operation WHERE state IN ('QUEUED','RUNNING')", Integer.class);
            if (outstanding != null && outstanding >= capacity) {
                throw new SqlOperationException(SqlOperationException.Code.CAPACITY);
            }
            jdbc.update("UPDATE sql_operation SET state = 'QUEUED', attempts = 0, result_json = NULL, updated_at = ?"
                            + " WHERE id = ? AND state IN ('FAILED','CANCELLED')", Timestamp.from(Instant.now()), id);
        });
    }

    /** {@inheritDoc} */
    @Override
    public void recover(Instant now, int maxAttempts) {
        jdbc.update("UPDATE sql_operation SET state = CASE WHEN attempts < ? THEN 'QUEUED' ELSE 'FAILED' END,"
                        + " lease_id = NULL, lease_expires_at = NULL, updated_at = ?"
                        + " WHERE state = 'RUNNING' AND lease_expires_at < ?",
                maxAttempts, Timestamp.from(now), Timestamp.from(now));
    }

    /** {@inheritDoc} */
    @Override
    public void heartbeat(UUID worker, String image, Instant now) {
        int changed = jdbc.update("UPDATE sql_worker_heartbeat SET runner_image = ?, seen_at = ? WHERE worker_id = ?",
                image, Timestamp.from(now), worker);
        if (changed == 0) {
            jdbc.update("INSERT INTO sql_worker_heartbeat (worker_id, runner_image, seen_at) VALUES (?, ?, ?)",
                    worker, image, Timestamp.from(now));
        }
    }

    /** {@inheritDoc} */
    @Override
    public void retire(UUID worker) {
        jdbc.update("DELETE FROM sql_worker_heartbeat WHERE worker_id = ?", worker);
    }

    /** {@inheritDoc} */
    @Override
    public int prune(Instant before) {
        return jdbc.update("DELETE FROM sql_worker_heartbeat WHERE seen_at < ?", Timestamp.from(before));
    }

    /** {@inheritDoc} */
    @Override
    public boolean available(String image, Instant since) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM sql_worker_heartbeat WHERE runner_image = ? AND seen_at >= ?",
                Integer.class, image, Timestamp.from(since));
        return count != null && count > 0;
    }

    /** {@inheritDoc} */
    @Override
    public long count(SqlWorkRecord.State state) {
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM sql_operation WHERE state = ?", Long.class, state.name());
        return count == null ? 0 : count;
    }

    /** {@inheritDoc} */
    @Override
    public Optional<Instant> oldestQueued() {
        Timestamp oldest = jdbc.queryForObject("SELECT MIN(created_at) FROM sql_operation WHERE state = 'QUEUED'",
                Timestamp.class);
        return Optional.ofNullable(oldest).map(Timestamp::toInstant);
    }

    private SqlWorkRecord read(ResultSet row) throws SQLException {
        String result = row.getString("result_json");
        String lease = row.getString("lease_id");
        return new SqlWorkRecord(UUID.fromString(row.getString("id")), row.getString("owner_id"),
                SqlJson.MAPPER.readValue(row.getString("request_json"), SqlOperationInput.class),
                row.getString("runner_image"), SqlWorkRecord.State.valueOf(row.getString("state")),
                lease == null ? null : UUID.fromString(lease), row.getInt("attempts"),
                result == null ? null : SqlJson.MAPPER.readValue(result, SqlOperationResult.class),
                row.getTimestamp("created_at").toInstant(), row.getTimestamp("updated_at").toInstant());
    }
}
