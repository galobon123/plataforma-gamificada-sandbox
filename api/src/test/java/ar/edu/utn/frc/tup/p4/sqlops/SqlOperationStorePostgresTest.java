package ar.edu.utn.frc.tup.p4.sqlops;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.sqlcontract.*;
import ar.edu.utn.frc.tup.p4.sqlops.adapter.persistence.JdbcSqlOperationStore;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlOperationException;
import ar.edu.utn.frc.tup.p4.sqlops.domain.SqlWorkRecord;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SqlOperationStorePostgresTest extends AbstractPostgresMigrationTest {
    private static final String IMAGE = "fixture/sql@sha256:" + "a".repeat(64);
    private JdbcSqlOperationStore store;
    private JdbcTemplate jdbc;

    @BeforeEach
    void store() {
        var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        jdbc = new JdbcTemplate(source);
        jdbc.update("DELETE FROM sql_operation");
        jdbc.update("DELETE FROM sql_worker_heartbeat");
        store = new JdbcSqlOperationStore(jdbc, new DataSourceTransactionManager(source));
    }

    static SqlOperationInput input(UUID id) { return SqlOperationFixtures.input(id); }

    private static SqlOperationResult result(SqlOperationInput input) {
        return new SqlOperationResult(1, input.operationId(), input.engineVersion(), input.exerciseSnapshot(), input.responseSnapshot(),
                SqlOperationResult.Status.COMPLETED, SqlJson.MAPPER.valueToTree(Map.of("problems", List.of())));
    }

    @Test
    void immutableAdmissionIsIdempotentAndGloballyBounded() {
        var input = input(UUID.randomUUID());
        var first = store.admit("practical", input, IMAGE, 1);
        assertThat(store.admit("practical", input, IMAGE, 1)).isEqualTo(first);
        assertThatThrownBy(() -> store.admit("another-service", input, IMAGE, 1))
                .isInstanceOf(SqlOperationException.class);
        assertThatThrownBy(() -> store.admit("practical", input(UUID.randomUUID()), IMAGE, 1))
                .isInstanceOf(SqlOperationException.class);
        var changed = new SqlOperationInput(1, input.operationId(), input.operation(), input.exerciseSnapshot(), input.responseSnapshot(),
                "different-context", input.engineVersion(), input.material(), null, input.limits());
        assertThatThrownBy(() -> store.admit("practical", changed, IMAGE, 1)).isInstanceOf(SqlOperationException.class);
    }

    @Test
    void expiredClaimsAreRecoveredAndOldWorkersCannotOverwriteTheRetry() {
        var input = input(UUID.randomUUID());
        store.admit("practical", input, IMAGE, 2);
        UUID oldLease = UUID.randomUUID();
        assertThat(store.claim(oldLease, Instant.now().minusSeconds(1), IMAGE)).isPresent();
        assertThat(store.claim(UUID.randomUUID(), Instant.now().plusSeconds(90), IMAGE)).isEmpty();
        store.recover(Instant.now(), 2);
        UUID newLease = UUID.randomUUID();
        assertThat(store.claim(newLease, Instant.now().plusSeconds(90), IMAGE)).isPresent();
        assertThat(store.complete(input.operationId(), oldLease, result(input))).isFalse();
        assertThat(store.complete(input.operationId(), newLease, result(input))).isTrue();
        assertThat(store.complete(input.operationId(), newLease, result(input))).isFalse();
        assertThat(store.find(input.operationId()).orElseThrow().attempts()).isEqualTo(2);
    }

    @Test
    void cancellationFencesCompletionAndAnExplicitRetryKeepsTheOriginalMaterial() {
        var input = input(UUID.randomUUID());
        store.admit("practical", input, IMAGE, 2);
        UUID lease = UUID.randomUUID();
        store.claim(lease, Instant.now().plusSeconds(90), IMAGE);
        store.cancel(input.operationId());
        assertThat(store.complete(input.operationId(), lease, result(input))).isFalse();
        assertThat(store.find(input.operationId()).orElseThrow().state()).isEqualTo(SqlWorkRecord.State.CANCELLED);
        store.retry(input.operationId(), 2);
        assertThat(store.find(input.operationId()).orElseThrow().input()).isEqualTo(input);
        assertThat(store.find(input.operationId()).orElseThrow().state()).isEqualTo(SqlWorkRecord.State.QUEUED);
    }

    @Test
    void failedInfrastructureNeverCreatesAnAcademicResultAndAvailabilityUsesOnlyHeartbeats() {
        var input = input(UUID.randomUUID());
        store.admit("practical", input, IMAGE, 2);
        UUID lease = UUID.randomUUID();
        store.claim(lease, Instant.now().plusSeconds(90), IMAGE);
        store.fail(input.operationId(), lease, 1);
        assertThat(store.find(input.operationId()).orElseThrow().state()).isEqualTo(SqlWorkRecord.State.FAILED);
        assertThat(store.find(input.operationId()).orElseThrow().result()).isNull();
        assertThat(store.available(IMAGE, Instant.now().minusSeconds(15))).isFalse();
        store.heartbeat(UUID.randomUUID(), IMAGE, Instant.now());
        assertThat(store.available(IMAGE, Instant.now().minusSeconds(15))).isTrue();
    }
    @Test
    void onlyTheCurrentLeaseHoldsRunningWorkAndARetiredWorkerStopsAdvertisingAtOnce() {
        var input = input(UUID.randomUUID());
        store.admit("practical", input, IMAGE, 2);
        UUID lease = UUID.randomUUID();
        assertThat(store.holds(input.operationId(), lease)).isFalse();
        store.claim(lease, Instant.now().plusSeconds(90), IMAGE);
        assertThat(store.holds(input.operationId(), lease)).isTrue();
        assertThat(store.holds(input.operationId(), UUID.randomUUID())).isFalse();
        store.cancel(input.operationId());
        assertThat(store.holds(input.operationId(), lease)).isFalse();
        UUID worker = UUID.randomUUID();
        store.heartbeat(worker, IMAGE, Instant.now());
        store.retire(worker);
        assertThat(store.available(IMAGE, Instant.now().minusSeconds(15))).isFalse();
    }

    @Test
    void pruningForgetsOnlyTheHeartbeatsOfWorkersThatStoppedWithoutRetiring() {
        Instant now = Instant.now();
        store.heartbeat(UUID.randomUUID(), IMAGE, now.minusSeconds(3600));
        store.heartbeat(UUID.randomUUID(), "fixture/sql@sha256:" + "b".repeat(64), now.minusSeconds(1200));
        UUID live = UUID.randomUUID();
        store.heartbeat(live, IMAGE, now);

        assertThat(store.prune(now.minusSeconds(600))).isEqualTo(2);

        assertThat(jdbc.queryForList("SELECT worker_id FROM sql_worker_heartbeat", UUID.class)).containsExactly(live);
        assertThat(store.available(IMAGE, now.minusSeconds(15))).isTrue();
        assertThat(store.prune(now.minusSeconds(600))).isZero();
    }

    @Test
    void theOldestQueuedAdmissionIgnoresRunningAndFinishedWork() {
        assertThat(store.oldestQueued()).isEmpty();
        var running = input(UUID.randomUUID());
        var older = input(UUID.randomUUID());
        var newer = input(UUID.randomUUID());
        for (var work : List.of(running, older, newer)) {
            store.admit("practical", work, IMAGE, 4);
        }
        Instant now = Instant.now();
        setCreated(running, now.minusSeconds(900));
        setCreated(older, now.minusSeconds(300));
        setCreated(newer, now.minusSeconds(10));
        assertThat(store.claim(UUID.randomUUID(), now.plusSeconds(90), IMAGE)).isPresent();

        assertThat(store.oldestQueued()).hasValueSatisfying(oldest ->
                assertThat(oldest).isBetween(now.minusSeconds(301), now.minusSeconds(299)));
    }

    private void setCreated(SqlOperationInput work, Instant created) {
        jdbc.update("UPDATE sql_operation SET created_at = ? WHERE id = ?", java.sql.Timestamp.from(created), work.operationId());
    }

    @Test
    void theRetiredWorkerRoleReceivesNoPrivilegesOnTheSqlQueue() {
        if (jdbc.queryForObject("SELECT COUNT(*) FROM pg_roles WHERE rolname = 'sandbox_worker'", Integer.class) == 0) {
            return;
        }
        for (String table : List.of("sql_operation", "sql_operation_capacity", "sql_worker_heartbeat")) {
            for (String privilege : List.of("SELECT", "INSERT", "UPDATE", "DELETE")) {
                assertThat(jdbc.queryForObject("SELECT has_table_privilege('sandbox_worker', ?, ?)", Boolean.class,
                        table, privilege)).as("%s on %s", privilege, table).isFalse();
            }
        }
    }

    @Test
    void visibleCancellationCannotTouchOfficialOrForeignWorkAndRetriesRespectCapacity() {
        var original = input(UUID.randomUUID());
        var visible = new SqlOperationInput(1, UUID.randomUUID(), ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperation.PREVIEW,
                original.exerciseSnapshot(), original.responseSnapshot(), original.contextId(), original.engineVersion(),
                SqlJson.MAPPER.valueToTree(Map.of("kind", "QUERY", "schema", "CREATE TABLE t(id INT)",
                        "datasets", List.of(Map.of("id", "visible", "seed", "INSERT INTO t VALUES(1)")))), "SELECT id FROM t", original.limits());
        var official = input(UUID.randomUUID());
        store.admit("practical", visible, IMAGE, 4);
        store.admit("practical", official, IMAGE, 4);
        store.admit("other", original, IMAGE, 4);
        store.cancelVisible("practical", original.contextId());
        assertThat(store.find(visible.operationId()).orElseThrow().state()).isEqualTo(SqlWorkRecord.State.CANCELLED);
        assertThat(store.find(official.operationId()).orElseThrow().state()).isEqualTo(SqlWorkRecord.State.QUEUED);
        assertThat(store.find(original.operationId()).orElseThrow().state()).isEqualTo(SqlWorkRecord.State.QUEUED);
        assertThatThrownBy(() -> store.retry(visible.operationId(), 2)).isInstanceOf(SqlOperationException.class);
        assertThat(store.claim(UUID.randomUUID(), Instant.now().plusSeconds(90), IMAGE,
                java.util.Set.of(official.operationId(), original.operationId()))).isEmpty();
    }

    @Test
    void aClaimerNeverWaitsOnARowAnotherClaimerHoldsAndTakesTheNextOne() throws Exception {
        var first = input(UUID.randomUUID());
        var second = input(UUID.randomUUID());
        store.admit("practical", first, IMAGE, 4);
        store.admit("practical", second, IMAGE, 4);
        Instant now = Instant.now();
        setCreated(first, now.minusSeconds(60));
        setCreated(second, now.minusSeconds(30));
        var source = new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        var otherClaimer = new org.springframework.transaction.support.TransactionTemplate(new DataSourceTransactionManager(source));
        var executor = java.util.concurrent.Executors.newSingleThreadExecutor();
        try {
            otherClaimer.executeWithoutResult(status -> {
                new JdbcTemplate(source).queryForList("SELECT id FROM sql_operation WHERE id = ? FOR UPDATE", first.operationId());
                var claim = executor.submit(() -> store.claim(UUID.randomUUID(), now.plusSeconds(90), IMAGE));
                try {
                    assertThat(claim.get(5, java.util.concurrent.TimeUnit.SECONDS)).hasValueSatisfying(work ->
                            assertThat(work.input().operationId()).isEqualTo(second.operationId()));
                } catch (Exception e) {
                    throw new AssertionError("The loser of the race idled instead of claiming the next row", e);
                }
            });
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void releasingInterruptedWorkRequeuesItWithoutCountingTheAttemptAndIsFencedByTheLease() {
        var input = input(UUID.randomUUID());
        store.admit("practical", input, IMAGE, 2);
        UUID lease = UUID.randomUUID();
        store.claim(lease, Instant.now().plusSeconds(90), IMAGE);

        store.release(input.operationId(), UUID.randomUUID());
        assertThat(store.find(input.operationId()).orElseThrow().state()).isEqualTo(SqlWorkRecord.State.RUNNING);

        store.release(input.operationId(), lease);
        var released = store.find(input.operationId()).orElseThrow();
        assertThat(released.state()).isEqualTo(SqlWorkRecord.State.QUEUED);
        assertThat(released.attempts()).isZero();
        assertThat(store.claim(UUID.randomUUID(), Instant.now().plusSeconds(90), IMAGE)).isPresent();
    }
}
