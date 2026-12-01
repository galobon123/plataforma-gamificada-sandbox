package ar.edu.utn.frc.tup.p4.executions.adapter.metrics;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Integration test verifying that {@link OutboxRelayMetrics} registers in Spring,
 * reads PostgreSQL database outbox counts, and exposes metrics on {@code /actuator/prometheus}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class OutboxRelayMetricsIntegrationTest extends AbstractPostgresMigrationTest {

    @LocalServerPort
    private int port;

    @Value("${local.management.port:${local.server.port}}")
    private int managementPort;

    @Autowired
    private MeterRegistry meterRegistry;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private final HttpClient client = HttpClient.newHttpClient();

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
    @DisplayName("Registers outbox gauges in the Spring application context")
    void registersMetersInSpringApplicationContext() {
        assertThat(meterRegistry.get("outbox.messages.pending").gauge()).isNotNull();
        assertThat(meterRegistry.get("outbox.messages.oldest.pending.age.seconds").gauge()).isNotNull();
        assertThat(meterRegistry.get("outbox.messages.quarantined").gauge()).isNotNull();
        assertThat(meterRegistry.get("outbox.messages.retrying").gauge()).isNotNull();
    }

    @Test
    @DisplayName("Rows in transient-failure backoff stay pending and are counted as retrying (issue #563)")
    void retryingGaugeCountsOnlyPendingRowsWithAScheduledRetry() {
        final UUID waiting = insertExecution();
        final UUID untouched = insertExecution();
        final UUID quarantined = insertExecution();
        insertOutboxRow(waiting, "PENDING", null, 30);
        insertOutboxRow(untouched, "PENDING", null, 20);
        insertOutboxRow(quarantined, "QUARANTINED", null, 10);
        jdbcTemplate.update("UPDATE outbox_messages SET next_retry_at = now() + interval '1 minute', "
                + "transient_failures = 2 WHERE aggregate_id = ?", waiting);

        // The gauges cache their queries for 2 s, so a read from a previous test may still be served.
        await().atMost(Duration.ofSeconds(6)).untilAsserted(() -> {
            assertThat(meterRegistry.get("outbox.messages.retrying").gauge().value()).isEqualTo(1.0);
            assertThat(meterRegistry.get("outbox.messages.pending").gauge().value()).isEqualTo(2.0);
            assertThat(meterRegistry.get("outbox.messages.quarantined").gauge().value()).isEqualTo(1.0);
        });
    }

    @Test
    @DisplayName("Gauges read real outbox counts and ages from PostgreSQL")
    void gaugesReadRealPostgresDatabase() {
        final UUID exec1 = insertExecution();
        final UUID exec2 = insertExecution();
        final UUID exec3 = insertExecution();

        // Seed: 2 PENDING, 1 QUARANTINED, 1 PUBLISHED
        insertOutboxRow(exec1, "PENDING", null, 100);
        insertOutboxRow(exec2, "PENDING", null, 50);
        insertOutboxRow(exec3, "QUARANTINED", null, 20);

        final double pending = meterRegistry.get("outbox.messages.pending").gauge().value();
        final double quarantined = meterRegistry.get("outbox.messages.quarantined").gauge().value();
        final double oldestAge = meterRegistry.get("outbox.messages.oldest.pending.age.seconds").gauge().value();

        assertThat(pending).isEqualTo(2.0);
        assertThat(quarantined).isEqualTo(1.0);
        assertThat(oldestAge).isGreaterThanOrEqualTo(50.0);
    }

    @Test
    @DisplayName("Prometheus endpoint exposes outbox metrics")
    void prometheusEndpointExposesOutboxMetrics() throws Exception {
        final UUID exec1 = insertExecution();
        insertOutboxRow(exec1, "PENDING", null, 10);

        final HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + managementPort + "/actuator/prometheus"))
                .GET()
                .build();
        final HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(200);
        final String body = response.body();
        assertThat(body).contains("outbox_messages_pending");
        assertThat(body).contains("outbox_messages_oldest_pending_age_seconds");
        assertThat(body).contains("outbox_messages_quarantined");
        assertThat(body).contains("outbox_messages_retrying");
    }

    private UUID insertExecution() {
        final UUID id = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, idempotency_key, profile_id, student_id, course_id, status, created_at, updated_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'java21-junit', 'student-test', 'course-test', 'COMPLETED', now(), now())",
                id, id.toString());
        return id;
    }

    private void insertOutboxRow(final UUID executionId, final String status, final String publishedAt, final int secondsAgo) {
        jdbcTemplate.update(
                "INSERT INTO outbox_messages (organization_id, id, aggregate_id, aggregate_type, type, payload, status, created_at, published_at) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'Execution', 'ExecutionCompleted', '{}'::jsonb, ?, now() - (? || ' seconds')::interval, ?)",
                UUID.randomUUID(), executionId, status, secondsAgo, publishedAt);
    }
}
