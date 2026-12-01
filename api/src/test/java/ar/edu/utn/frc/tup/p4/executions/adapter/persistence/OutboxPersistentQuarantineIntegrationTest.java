package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.executions.adapter.OutboxRelay;
import ar.edu.utn.frc.tup.p4.executions.domain.PublishOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCompletedEventPublisher;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Integration test verifying persistent quarantine of outbox poison rows (Issue #397).
 * Ensures that rows reaching max attempts transition to QUARANTINED in PostgreSQL,
 * record attempts, last_error, and quarantined_at, and survive OutboxRelay recreation (restarts).
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OutboxPersistentQuarantineIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String PRODUCER_ID = "sandbox-api";
    private static final int MAX_ATTEMPTS = 3;
    private static final int BATCH_SIZE = 10;

    @Autowired
    private SpringDataOutboxRepository repository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private ExecutionCompletedEventPublisher publisher;

    @DynamicPropertySource
    static void datasourceProperties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
        // The test drives relayPendingMessages() by hand: the scheduled relay of the context must not race with it.
        registry.add("app.outbox.relay.fixed-delay-ms", () -> "600000");
    }

    @BeforeEach
    void cleanUp() {
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM executions");
        publisher = mock(ExecutionCompletedEventPublisher.class);
    }

    @Test
    @DisplayName("Poison row is quarantined persistently and survives relay restart")
    void quarantinedRowSurvivesRelayRestart() {
        final UUID executionId = insertExecution();
        final UUID poisonMessageId = UUID.randomUUID();

        jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, created_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', ?::jsonb, 'PENDING', now())",
                poisonMessageId, executionId, "{\"invalid_format\": true}");

        OutboxRelay relay1 = new OutboxRelay(
                repository, publisher, objectMapper, transactionManager, PRODUCER_ID, BATCH_SIZE, MAX_ATTEMPTS);

        relay1.relayPendingMessages();
        Map<String, Object> stateAfter1 = getOutboxRow(poisonMessageId);
        assertThat(stateAfter1.get("status")).isEqualTo("PENDING");
        assertThat(((Number) stateAfter1.get("attempts")).intValue()).isEqualTo(1);
        assertThat(stateAfter1.get("last_error")).isNotNull();
        assertThat(stateAfter1.get("quarantined_at")).isNull();

        relay1.relayPendingMessages();
        Map<String, Object> stateAfter2 = getOutboxRow(poisonMessageId);
        assertThat(stateAfter2.get("status")).isEqualTo("PENDING");
        assertThat(((Number) stateAfter2.get("attempts")).intValue()).isEqualTo(2);

        relay1.relayPendingMessages();
        Map<String, Object> stateAfter3 = getOutboxRow(poisonMessageId);
        assertThat(stateAfter3.get("status")).isEqualTo("QUARANTINED");
        assertThat(((Number) stateAfter3.get("attempts")).intValue()).isEqualTo(3);
        assertThat(stateAfter3.get("last_error")).isNotNull();
        assertThat(stateAfter3.get("quarantined_at")).isNotNull();

        when(publisher.publishAndConfirm(anyString(), any(), any(), any(), any()))
                .thenReturn(PublishOutcome.CONFIRMED);
        final UUID healthyExecutionId = insertExecution();
        final UUID healthyMessageId = UUID.randomUUID();
        final String healthyPayload = "{\"specversion\":\"1.0\",\"id\":\"" + UUID.randomUUID()
                + "\",\"source\":\"/api/sandbox/executions\",\"type\":\"ExecutionCompleted\","
                + "\"time\":\"2026-10-21T10:00:00Z\",\"datacontenttype\":\"application/json\","
                + "\"data\":{\"executionId\":\"" + healthyExecutionId + "\",\"idempotencyKey\":\"sub-1:1\","
                + "\"studentId\":\"student-123\",\"courseId\":\"course-456\",\"profileId\":\"java21-junit\","
                + "\"status\":\"COMPLETED\"}}";

        jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, created_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', ?::jsonb, 'PENDING', now())",
                healthyMessageId, healthyExecutionId, healthyPayload);

        // Recreate OutboxRelay instance, simulating service restart!
        OutboxRelay relayAfterRestart = new OutboxRelay(
                repository, publisher, objectMapper, transactionManager, PRODUCER_ID, BATCH_SIZE, MAX_ATTEMPTS);

        relayAfterRestart.relayPendingMessages();

        Map<String, Object> poisonStateAfterRestart = getOutboxRow(poisonMessageId);
        assertThat(poisonStateAfterRestart.get("status")).isEqualTo("QUARANTINED");
        assertThat(((Number) poisonStateAfterRestart.get("attempts")).intValue()).isEqualTo(3);

        Map<String, Object> healthyState = getOutboxRow(healthyMessageId);
        assertThat(healthyState.get("status")).isEqualTo("PUBLISHED");
        assertThat(healthyState.get("published_at")).isNotNull();

        List<OutboxMessageEntity> pending = repository.findPendingOrderedByCreatedAtSkipLocked(10, Instant.now());
        assertThat(pending).noneMatch(m -> m.getId().equals(poisonMessageId));
    }

    @Test
    @DisplayName("Issue #568: concurrent quarantine while publishing does not revert row to PUBLISHED")
    void concurrentQuarantineWhilePublishingDoesNotRevertRowToPublished() {
        final UUID executionId = insertExecution();
        final UUID messageId = UUID.randomUUID();
        final String healthyPayload = "{\"specversion\":\"1.0\",\"id\":\"" + UUID.randomUUID()
                + "\",\"source\":\"/api/sandbox/executions\",\"type\":\"ExecutionCompleted\","
                + "\"time\":\"2026-10-21T10:00:00Z\",\"datacontenttype\":\"application/json\","
                + "\"data\":{\"executionId\":\"" + executionId + "\",\"idempotencyKey\":\"sub-1:1\","
                + "\"studentId\":\"student-123\",\"courseId\":\"course-456\",\"profileId\":\"java21-junit\","
                + "\"status\":\"COMPLETED\"}}";

        jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, created_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', ?::jsonb, 'PENDING', now())",
                messageId, executionId, healthyPayload);

        when(publisher.publishAndConfirm(anyString(), any(), any(), any(), any())).thenAnswer(inv -> {
            // Simulate another replica quarantining the row after this replica read it as a detached entity
            jdbcTemplate.update(
                    "UPDATE outbox_messages SET status = 'QUARANTINED', attempts = 3, "
                            + "last_error = 'quarantined concurrently', quarantined_at = now() WHERE id = ?",
                    messageId);
            return PublishOutcome.CONFIRMED;
        });

        OutboxRelay relay = new OutboxRelay(
                repository, publisher, objectMapper, transactionManager, PRODUCER_ID, BATCH_SIZE, MAX_ATTEMPTS);

        relay.relayPendingMessages();

        Map<String, Object> stateAfter = getOutboxRow(messageId);
        assertThat(stateAfter.get("status")).isEqualTo("QUARANTINED");
        assertThat(((Number) stateAfter.get("attempts")).intValue()).isEqualTo(3);
        assertThat(stateAfter.get("last_error")).isEqualTo("quarantined concurrently");
        assertThat(stateAfter.get("quarantined_at")).isNotNull();
        assertThat(stateAfter.get("published_at")).isNull();
    }

    private UUID insertExecution() {
        final UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, idempotency_key, profile_id, student_id, course_id, status, created_at, updated_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'java21-junit', 'student-test', 'course-test', 'COMPLETED', now(), now())",
                id, id.toString());
        return id;
    }

    private Map<String, Object> getOutboxRow(final UUID id) {
        return jdbcTemplate.queryForMap(
                "SELECT status, attempts, last_error, quarantined_at, published_at FROM outbox_messages WHERE id = ?",
                id);
    }
}
