package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test for outbox messages retention and batch purging (issue #398).
 * Verifies that published messages older than the cutoff are purged by batches,
 * while recent published messages, pending messages, and quarantined messages
 * are strictly preserved.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OutboxRetentionIntegrationTest extends AbstractPostgresMigrationTest {

    @Autowired
    private SpringDataOutboxRepository repository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
    }

    @BeforeEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM executions");
    }

    @Test
    @DisplayName("Partial index idx_outbox_messages_published_at exists on outbox_messages")
    void partialIndexExistsOnOutboxMessages() {
        final Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pg_indexes "
                        + "WHERE tablename = 'outbox_messages' "
                        + "AND indexname = 'idx_outbox_messages_published_at'",
                Integer.class);
        assertThat(count).isEqualTo(1);
    }

    @Test
    @Transactional
    @DisplayName("Purges published messages older than cutoff while keeping recent published messages")
    void purgesPublishedMessagesOlderThanCutoff() {
        final UUID exec1 = insertExecution();
        final UUID exec2 = insertExecution();

        final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        final Instant cutoff = now.minus(30, ChronoUnit.DAYS);

        final UUID oldPublished = insertOutboxRow(exec1, "ExecutionCompleted", "PUBLISHED",
                cutoff.minus(5, ChronoUnit.DAYS), cutoff.minus(5, ChronoUnit.DAYS));
        final UUID recentPublished = insertOutboxRow(exec2, "ExecutionCompleted", "PUBLISHED",
                cutoff.plus(1, ChronoUnit.DAYS), cutoff.plus(1, ChronoUnit.DAYS));

        final int deleted = repository.deletePublishedBefore(cutoff, 100);

        assertThat(deleted).isEqualTo(1);
        assertThat(repository.existsById(oldPublished)).isFalse();
        assertThat(repository.existsById(recentPublished)).isTrue();
    }

    @Test
    @Transactional
    @DisplayName("Never purges pending messages even if created before cutoff")
    void neverPurgesPendingMessages() {
        final UUID exec = insertExecution();

        final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        final Instant cutoff = now.minus(30, ChronoUnit.DAYS);

        final UUID oldPending = insertOutboxRow(exec, "ExecutionCompleted", "PENDING",
                cutoff.minus(40, ChronoUnit.DAYS), null);

        final int deleted = repository.deletePublishedBefore(cutoff, 100);

        assertThat(deleted).isZero();
        assertThat(repository.existsById(oldPending)).isTrue();
    }

    @Test
    @Transactional
    @DisplayName("Never purges quarantined messages")
    void neverPurgesQuarantinedMessages() {
        final UUID exec = insertExecution();

        final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        final Instant cutoff = now.minus(30, ChronoUnit.DAYS);

        final UUID oldQuarantined = insertOutboxRow(exec, "ExecutionCompleted", "QUARANTINED",
                cutoff.minus(40, ChronoUnit.DAYS), null);

        final int deleted = repository.deletePublishedBefore(cutoff, 100);

        assertThat(deleted).isZero();
        assertThat(repository.existsById(oldQuarantined)).isTrue();
    }

    @Test
    @Transactional
    @DisplayName("Edge case: message published exactly at cutoff is not purged (< cutoff)")
    void edgeCasePublishedExactlyAtCutoffIsNotPurged() {
        final UUID exec = insertExecution();

        final Instant cutoff = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(30, ChronoUnit.DAYS);

        final UUID atCutoff = insertOutboxRow(exec, "ExecutionCompleted", "PUBLISHED",
                cutoff, cutoff);

        final int deleted = repository.deletePublishedBefore(cutoff, 100);

        assertThat(deleted).isZero();
        assertThat(repository.existsById(atCutoff)).isTrue();
    }

    @Test
    @Transactional
    @DisplayName("Drains a large backlog of published messages in batches")
    void drainsLargeBacklogInBatches() {
        final Instant cutoff = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(30, ChronoUnit.DAYS);
        for (int i = 1; i <= 5; i++) {
            final UUID exec = insertExecution();
            insertOutboxRow(exec, "ExecutionCompleted", "PUBLISHED",
                    cutoff.minus(i, ChronoUnit.DAYS), cutoff.minus(i, ChronoUnit.DAYS));
        }

        final int batchSize = 2;
        final int firstBatch = repository.deletePublishedBefore(cutoff, batchSize);
        assertThat(firstBatch).isEqualTo(2);

        final int secondBatch = repository.deletePublishedBefore(cutoff, batchSize);
        assertThat(secondBatch).isEqualTo(2);

        final int thirdBatch = repository.deletePublishedBefore(cutoff, batchSize);
        assertThat(thirdBatch).isEqualTo(1);

        final int fourthBatch = repository.deletePublishedBefore(cutoff, batchSize);
        assertThat(fourthBatch).isZero();
    }

    @Test
    @Transactional
    @DisplayName("Idempotent when no matching rows exist")
    void idempotentWhenNoMatchingRowsExist() {
        final Instant cutoff = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(30, ChronoUnit.DAYS);

        final int deleted = repository.deletePublishedBefore(cutoff, 100);
        assertThat(deleted).isZero();
    }

    private UUID insertExecution() {
        final UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, 'COMPLETED')",
                id, "idem-" + id);
        return id;
    }

    private UUID insertOutboxRow(final UUID aggregateId, final String type, final String status,
                                 final Instant createdAt, final Instant publishedAt) {
        final UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, "
                        + "created_at, published_at) VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', ?, '{}'::jsonb, ?, ?, ?)",
                id, aggregateId, type, status,
                Timestamp.from(createdAt),
                publishedAt == null ? null : Timestamp.from(publishedAt));
        return id;
    }
}
