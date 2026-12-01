package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.springframework.test.annotation.DirtiesContext;

/**
 * Prueba T-01-08 la query de lectura del relay contra Postgres real: usa
 * {@code FOR UPDATE SKIP LOCKED}, que H2 no soporta con la misma semántica,
 * asi que sigue el mismo patrón Testcontainers que
 * {@code ExecutionApplicationServiceIntegrationTest}.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SpringDataOutboxRepositoryIntegrationTest extends AbstractPostgresMigrationTest {

    @Autowired
    private SpringDataOutboxRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
    }

    @Test
    @Transactional
    void returnsOnlyPendingExecutionCompletedRowsOrderedByCreatedAt() {
        UUID execution1 = insertExecution();
        UUID execution2 = insertExecution();
        UUID execution3 = insertExecution();
        UUID execution4 = insertExecution();
        UUID execution5 = insertExecution();

        UUID olderPending = insertOutboxRow(
                execution1, "ExecutionCompleted", Instant.parse("2026-01-01T00:00:00Z"), null);
        insertOutboxRow(execution2, "UnknownEvent", Instant.parse("2026-01-01T12:00:00Z"), null);
        UUID newerPending = insertOutboxRow(
                execution3, "ExecutionCompleted", Instant.parse("2026-01-02T00:00:00Z"), null);
        insertOutboxRow(execution4, "ExecutionCompleted", Instant.parse("2026-01-03T00:00:00Z"),
                Instant.parse("2026-01-03T00:05:00Z"));
        insertOutboxRow(execution5, "WorkRequested", Instant.parse("2026-01-01T06:00:00Z"), null);

        List<OutboxMessageEntity> pending = repository.findPendingOrderedByCreatedAtSkipLocked(100, Instant.now());

        assertEquals(2, pending.size());
        assertEquals(olderPending, pending.get(0).getId());
        assertEquals(newerPending, pending.get(1).getId());
    }

    /**
     * Rows of the retired RabbitMQ queue stay in the table with {@code published_at} null: the
     * query must not return them, otherwise the relay would hit them every cycle.
     */
    @Test
    @Transactional
    void doesNotReturnAPendingHistoricalWorkRequestedRow() {
        UUID historical = insertOutboxRow(
                insertExecution(), "WorkRequested", Instant.parse("2026-01-01T00:00:00Z"), null);

        List<OutboxMessageEntity> pending = repository.findPendingOrderedByCreatedAtSkipLocked(100, Instant.now());

        assertEquals(0, pending.stream().filter(row -> row.getId().equals(historical)).count());
    }

    @Test
    @Transactional
    void returnsAtMostBatchSizeRowsOldestFirstAndSubsequentCallReturnsRemaining() {
        UUID execution1 = insertExecution();
        UUID execution2 = insertExecution();
        UUID execution3 = insertExecution();
        UUID execution4 = insertExecution();
        UUID execution5 = insertExecution();

        UUID first = insertOutboxRow(
                execution1, "ExecutionCompleted", Instant.parse("2026-01-01T01:00:00Z"), null);
        UUID second = insertOutboxRow(
                execution2, "ExecutionCompleted", Instant.parse("2026-01-01T02:00:00Z"), null);
        UUID third = insertOutboxRow(
                execution3, "ExecutionCompleted", Instant.parse("2026-01-01T03:00:00Z"), null);
        UUID fourth = insertOutboxRow(
                execution4, "ExecutionCompleted", Instant.parse("2026-01-01T04:00:00Z"), null);
        UUID fifth = insertOutboxRow(
                execution5, "ExecutionCompleted", Instant.parse("2026-01-01T05:00:00Z"), null);

        List<OutboxMessageEntity> firstBatch = repository.findPendingOrderedByCreatedAtSkipLocked(2, Instant.now());
        assertEquals(2, firstBatch.size());
        assertEquals(first, firstBatch.get(0).getId());
        assertEquals(second, firstBatch.get(1).getId());

        for (OutboxMessageEntity row : firstBatch) {
            row.markPublished(Instant.now());
            repository.save(row);
        }

        assertEquals("PUBLISHED", repository.findById(first).orElseThrow().getStatus());
        assertEquals("PUBLISHED", repository.findById(second).orElseThrow().getStatus());

        List<OutboxMessageEntity> secondBatch = repository.findPendingOrderedByCreatedAtSkipLocked(2, Instant.now());
        assertEquals(2, secondBatch.size());
        assertEquals(third, secondBatch.get(0).getId());
        assertEquals(fourth, secondBatch.get(1).getId());

        for (OutboxMessageEntity row : secondBatch) {
            row.markPublished(Instant.now());
            repository.save(row);
        }

        assertEquals("PUBLISHED", repository.findById(third).orElseThrow().getStatus());
        assertEquals("PUBLISHED", repository.findById(fourth).orElseThrow().getStatus());

        List<OutboxMessageEntity> thirdBatch = repository.findPendingOrderedByCreatedAtSkipLocked(2, Instant.now());
        assertEquals(1, thirdBatch.size());
        assertEquals(fifth, thirdBatch.get(0).getId());
        assertEquals("PENDING", repository.findById(fifth).orElseThrow().getStatus());
    }

    @Test
    @Transactional
    void markedPublishedRowPersistsPublishedStatusInDatabaseAndIsExcludedFromPending() {
        UUID executionId = insertExecution();
        UUID outboxId = insertOutboxRow(executionId, "ExecutionCompleted", Instant.now(), null);

        OutboxMessageEntity entity = repository.findById(outboxId).orElseThrow();
        assertEquals("PENDING", entity.getStatus());

        int updated = repository.markPublished(outboxId, Instant.now());
        assertEquals(1, updated);

        String dbStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM outbox_messages WHERE id = ?", String.class, outboxId);
        assertEquals("PUBLISHED", dbStatus);

        List<OutboxMessageEntity> pending = repository.findPendingOrderedByCreatedAtSkipLocked(10, Instant.now());
        assertEquals(0, pending.stream().filter(row -> row.getId().equals(outboxId)).count());
    }

    /** Issue #568: atomic markPublished must not overwrite a row that another replica moved to QUARANTINED. */
    @Test
    @Transactional
    void markPublishedDoesNotOverwriteQuarantinedRow() {
        UUID executionId = insertExecution();
        UUID outboxId = insertOutboxRow(executionId, "ExecutionCompleted", Instant.now(), null);
        jdbcTemplate.update(
                "UPDATE outbox_messages SET status = 'QUARANTINED', attempts = 5, quarantined_at = now() WHERE id = ?",
                outboxId);

        int updated = repository.markPublished(outboxId, Instant.now());

        assertEquals(0, updated);
        String dbStatus = jdbcTemplate.queryForObject(
                "SELECT status FROM outbox_messages WHERE id = ?", String.class, outboxId);
        Integer attempts = jdbcTemplate.queryForObject(
                "SELECT attempts FROM outbox_messages WHERE id = ?", Integer.class, outboxId);
        Instant publishedAt = jdbcTemplate.queryForObject(
                "SELECT published_at FROM outbox_messages WHERE id = ?", Instant.class, outboxId);
        assertEquals("QUARANTINED", dbStatus);
        assertEquals(5, attempts);
        assertNull(publishedAt);
    }

    @Test
    @Transactional
    void rowsWithTheSameCreatedAtComeBackInIdOrderSoBatchesAreDeterministic() {
        Instant sameInstant = Instant.parse("2026-01-01T00:00:00Z");
        List<UUID> inserted = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            inserted.add(insertOutboxRow(insertExecution(), "ExecutionCompleted", sameInstant, null));
        }
        List<String> expectedIds = inserted.stream().map(UUID::toString).sorted().toList();

        List<OutboxMessageEntity> firstBatch = repository.findPendingOrderedByCreatedAtSkipLocked(2, Instant.now());
        List<OutboxMessageEntity> wholeQueue = repository.findPendingOrderedByCreatedAtSkipLocked(10, Instant.now());

        assertEquals(expectedIds.subList(0, 2),
                firstBatch.stream().map(row -> row.getId().toString()).toList());
        assertEquals(expectedIds, wholeQueue.stream().map(row -> row.getId().toString()).toList());
    }

    private UUID insertExecution() {
        Execution execution = Execution.createForSource(
                "submission-" + UUID.randomUUID() + ":1",
                "java21-junit",
                "student-1",
                "course-1",
                TestOrganizationIds.ORGANIZATION_ID,
                "fingerprint"
        );
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, idempotency_key, profile_id, student_id, course_id, status, created_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?, ?, ?, ?, ?, now())",
                execution.getId(), execution.getIdempotencyKey(), execution.getProfileId(),
                execution.getStudentId(), "course-1", execution.getStatus().name());
        return UUID.fromString(execution.getId());
    }

    private UUID insertOutboxRow(UUID aggregateId, String type, Instant createdAt, Instant publishedAt) {
        UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, "
                        + "created_at, published_at) VALUES ('11111111-1111-4111-8111-111111111111', ?::uuid, ?::uuid, 'Execution', ?, "
                        + "'{}', 'PENDING', ?, ?)",
                id, aggregateId, type, java.sql.Timestamp.from(createdAt),
                publishedAt == null ? null : java.sql.Timestamp.from(publishedAt));
        return id;
    }

    /** The wait of a transient failure is judged by the application clock that wrote it, not by Postgres. */
    @Test
    @Transactional
    void waitingRowsAreComparedWithTheInstantTheRelayPassesNotWithThePostgresClock() {
        Instant retryAt = Instant.parse("2100-01-01T00:00:00Z");
        UUID waiting = insertOutboxRow(insertExecution(), "ExecutionCompleted", Instant.now(), null);
        UUID never = insertOutboxRow(insertExecution(), "ExecutionCompleted", Instant.now(), null);
        jdbcTemplate.update("UPDATE outbox_messages SET next_retry_at = ? WHERE id = ?",
                java.sql.Timestamp.from(retryAt), waiting);

        List<UUID> beforeDue = repository.findPendingOrderedByCreatedAtSkipLocked(100, retryAt.minusSeconds(1))
                .stream().map(OutboxMessageEntity::getId).toList();
        List<UUID> atDue = repository.findPendingOrderedByCreatedAtSkipLocked(100, retryAt)
                .stream().map(OutboxMessageEntity::getId).toList();

        assertEquals(false, beforeDue.contains(waiting));
        assertEquals(true, beforeDue.contains(never));
        assertEquals(true, atDue.contains(waiting));
        assertEquals(true, atDue.contains(never));
    }
}
