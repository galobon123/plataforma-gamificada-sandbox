package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.domain.port.OutboxRedrive;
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

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test for the operational re-drive of quarantined outbox rows (issue #563) against
 * a real PostgreSQL: the row goes back to PENDING with a fresh retry budget and the relay query
 * picks it up again; rows in any other state are left alone.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OutboxRedriveIntegrationTest extends AbstractPostgresMigrationTest {

    private static final Instant WINDOW_START = Instant.parse("2026-10-21T00:00:00Z");
    private static final Instant WINDOW_END = Instant.parse("2026-10-22T00:00:00Z");

    @Autowired
    private OutboxRedrive outboxRedrive;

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
    @DisplayName("Re-driving by id returns the quarantined row to PENDING and the relay query sees it again")
    void redriveByIdReturnsTheRowToPending() {
        final UUID id = insertQuarantined(Instant.parse("2026-10-21T10:00:00Z"));
        assertThat(repository.findPendingOrderedByCreatedAtSkipLocked(10, Instant.now())).isEmpty();

        assertThat(outboxRedrive.redriveById(id)).isTrue();

        final Map<String, Object> row = getOutboxRow(id);
        assertThat(row.get("status")).isEqualTo("PENDING");
        assertThat(((Number) row.get("attempts")).intValue()).isZero();
        assertThat(((Number) row.get("transient_failures")).intValue()).isZero();
        assertThat(row.get("quarantined_at")).isNull();
        assertThat(row.get("next_retry_at")).isNull();
        assertThat(row.get("published_at")).isNull();
        assertThat(row.get("last_error")).isEqualTo("bad payload");
        assertThat(repository.findPendingOrderedByCreatedAtSkipLocked(10, Instant.now()))
                .extracting(OutboxMessageEntity::getId).containsExactly(id);
        assertThat(repository.countQuarantined()).isZero();
    }

    @Test
    @DisplayName("Re-driving by id leaves pending, published and unknown rows untouched")
    void redriveByIdOnlyTouchesQuarantinedRows() {
        final UUID pending = insertRow("PENDING", 2, null, null);
        final UUID published = insertRow("PUBLISHED", 0, null, Instant.parse("2026-10-21T10:00:00Z"));

        assertThat(outboxRedrive.redriveById(pending)).isFalse();
        assertThat(outboxRedrive.redriveById(published)).isFalse();
        assertThat(outboxRedrive.redriveById(UUID.randomUUID())).isFalse();

        assertThat(((Number) getOutboxRow(pending).get("attempts")).intValue()).isEqualTo(2);
        assertThat(getOutboxRow(published).get("status")).isEqualTo("PUBLISHED");
    }

    @Test
    @DisplayName("Re-driving by date range resets only rows quarantined inside [from, to)")
    void redriveByRangeResetsOnlyRowsQuarantinedInsideTheWindow() {
        final UUID before = insertQuarantined(WINDOW_START.minusSeconds(1));
        final UUID atStart = insertQuarantined(WINDOW_START);
        final UUID inside = insertQuarantined(Instant.parse("2026-10-21T12:00:00Z"));
        final UUID atEnd = insertQuarantined(WINDOW_END);
        final UUID pending = insertRow("PENDING", 0, null, null);

        final int reset = outboxRedrive.redriveQuarantinedBetween(WINDOW_START, WINDOW_END);

        assertThat(reset).isEqualTo(2);
        assertThat(getOutboxRow(atStart).get("status")).isEqualTo("PENDING");
        assertThat(getOutboxRow(inside).get("status")).isEqualTo("PENDING");
        assertThat(getOutboxRow(before).get("status")).isEqualTo("QUARANTINED");
        assertThat(getOutboxRow(atEnd).get("status")).isEqualTo("QUARANTINED");
        assertThat(getOutboxRow(pending).get("status")).isEqualTo("PENDING");
        assertThat(repository.countQuarantined()).isEqualTo(2);
    }

    @Test
    @DisplayName("Re-driving an empty window resets nothing")
    void redriveByRangeWithNothingQuarantinedReturnsZero() {
        assertThat(outboxRedrive.redriveQuarantinedBetween(WINDOW_START, WINDOW_END)).isZero();
    }

    private UUID insertQuarantined(final Instant quarantinedAt) {
        return insertRow("QUARANTINED", 5, quarantinedAt, null);
    }

    private UUID insertRow(final String status, final int attempts, final Instant quarantinedAt,
                           final Instant publishedAt) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, idempotency_key, profile_id, student_id, course_id, status, created_at, updated_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'java21-junit', 'student-test', 'course-test', 'COMPLETED', now(), now())",
                executionId, executionId.toString());
        final UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, created_at, "
                        + "attempts, last_error, quarantined_at, published_at, next_retry_at, transient_failures) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', '{}'::jsonb, ?, now(), ?, 'bad payload', "
                        + "?, ?, now() + interval '1 hour', 3)",
                id, executionId, status, attempts,
                quarantinedAt == null ? null : java.sql.Timestamp.from(quarantinedAt),
                publishedAt == null ? null : java.sql.Timestamp.from(publishedAt));
        return id;
    }

    private Map<String, Object> getOutboxRow(final UUID id) {
        return jdbcTemplate.queryForMap(
                "SELECT status, attempts, transient_failures, last_error, quarantined_at, published_at, "
                        + "next_retry_at FROM outbox_messages WHERE id = ?",
                id);
    }
}
