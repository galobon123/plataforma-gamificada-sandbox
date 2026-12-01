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

import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Integration test for the transient-failure path of the outbox relay (issue #563): a broker that
 * stays down for more than {@code max-attempts} cycles never quarantines a valid row, the retry
 * waits for {@code next_retry_at}, and an unparseable payload still ends in quarantine.
 */
@SpringBootTest
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OutboxTransientRetryIntegrationTest extends AbstractPostgresMigrationTest {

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

    private OutboxRelay relay;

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
    void setUp() {
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM executions");
        publisher = mock(ExecutionCompletedEventPublisher.class);
        relay = new OutboxRelay(
                repository, publisher, objectMapper, transactionManager, PRODUCER_ID, BATCH_SIZE, MAX_ATTEMPTS);
    }

    @Test
    @DisplayName("A broker down for more than max-attempts cycles keeps the row PENDING and publishes it on recovery")
    void brokerDownBeyondMaxAttemptsNeverQuarantinesAndRecovers() {
        final UUID messageId = insertValidMessage();
        when(publisher.publishAndConfirm(anyString(), any(), any(), any(), any()))
                .thenReturn(PublishOutcome.BROKER_UNAVAILABLE);

        for (int cycle = 1; cycle <= MAX_ATTEMPTS + 2; cycle++) {
            makeDue(messageId);
            relay.relayPendingMessages();

            final Map<String, Object> row = getOutboxRow(messageId);
            assertThat(row.get("status")).isEqualTo("PENDING");
            assertThat(((Number) row.get("attempts")).intValue()).isZero();
            assertThat(((Number) row.get("transient_failures")).intValue()).isEqualTo(cycle);
            assertThat(row.get("quarantined_at")).isNull();
            assertThat(row.get("next_retry_at")).isNotNull();
            assertThat(row.get("last_error")).isNotNull();
        }

        when(publisher.publishAndConfirm(anyString(), any(), any(), any(), any()))
                .thenReturn(PublishOutcome.CONFIRMED);
        makeDue(messageId);
        relay.relayPendingMessages();

        final Map<String, Object> published = getOutboxRow(messageId);
        assertThat(published.get("status")).isEqualTo("PUBLISHED");
        assertThat(published.get("published_at")).isNotNull();
        assertThat(published.get("next_retry_at")).isNull();
    }

    @Test
    @DisplayName("A row waiting for its next_retry_at is not picked up by the next cycle")
    void rowInBackoffIsSkippedUntilItIsDue() {
        final UUID messageId = insertValidMessage();
        when(publisher.publishAndConfirm(anyString(), any(), any(), any(), any()))
                .thenReturn(PublishOutcome.BROKER_UNAVAILABLE);

        relay.relayPendingMessages();
        relay.relayPendingMessages();
        relay.relayPendingMessages();

        verify(publisher, times(1)).publishAndConfirm(anyString(), any(), any(), any(), any());
        assertThat(((Number) getOutboxRow(messageId).get("transient_failures")).intValue()).isEqualTo(1);

        makeDue(messageId);
        relay.relayPendingMessages();

        verify(publisher, times(2)).publishAndConfirm(anyString(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("An unparseable payload is a contract failure and still ends in QUARANTINED")
    void invalidPayloadIsQuarantinedAtMaxAttempts() {
        final UUID messageId = insertMessage("{\"invalid_format\": true}");

        for (int cycle = 1; cycle <= MAX_ATTEMPTS; cycle++) {
            relay.relayPendingMessages();
        }

        final Map<String, Object> row = getOutboxRow(messageId);
        assertThat(row.get("status")).isEqualTo("QUARANTINED");
        assertThat(((Number) row.get("attempts")).intValue()).isEqualTo(MAX_ATTEMPTS);
        assertThat(((Number) row.get("transient_failures")).intValue()).isZero();
        assertThat(row.get("quarantined_at")).isNotNull();
        assertThat(row.get("next_retry_at")).isNull();
        verify(publisher, times(0)).publishAndConfirm(anyString(), any(), any(), any(), any());
    }

    private void makeDue(final UUID messageId) {
        jdbcTemplate.update(
                "UPDATE outbox_messages SET next_retry_at = now() - interval '1 second' "
                        + "WHERE id = ? AND next_retry_at IS NOT NULL", messageId);
    }

    private UUID insertValidMessage() {
        final UUID executionId = insertExecution();
        return insertMessage(executionId, "{\"specversion\":\"1.0\",\"id\":\"" + UUID.randomUUID()
                + "\",\"source\":\"/api/sandbox/executions\",\"type\":\"ExecutionCompleted\","
                + "\"time\":\"2026-10-22T10:00:00Z\",\"datacontenttype\":\"application/json\","
                + "\"data\":{\"executionId\":\"" + executionId + "\",\"idempotencyKey\":\"sub-1:1\","
                + "\"studentId\":\"student-123\",\"courseId\":\"course-456\",\"profileId\":\"java21-junit\","
                + "\"status\":\"COMPLETED\"}}");
    }

    private UUID insertMessage(final String payload) {
        return insertMessage(insertExecution(), payload);
    }

    private UUID insertMessage(final UUID executionId, final String payload) {
        final UUID messageId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, created_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', ?::jsonb, 'PENDING', now())",
                messageId, executionId, payload);
        return messageId;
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
                "SELECT status, attempts, transient_failures, last_error, quarantined_at, published_at, "
                        + "next_retry_at FROM outbox_messages WHERE id = ?",
                id);
    }
}
