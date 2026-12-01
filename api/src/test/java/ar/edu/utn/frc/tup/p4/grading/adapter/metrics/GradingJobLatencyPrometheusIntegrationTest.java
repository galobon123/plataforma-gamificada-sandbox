package ar.edu.utn.frc.tup.p4.grading.adapter.metrics;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.adapter.ReceiveGradingResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.beans.factory.annotation.Value;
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
import java.util.UUID;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test verifying that job latency timers are exposed on
 * {@code /actuator/prometheus} and increment upon job completion (Issue #404).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingJobLatencyPrometheusIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String RUN = "run-prom-1";
    private static final String CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
            + "\"image\":\"runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa\","
            + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
            + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";

    private static final String RESULT = "{\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"},"
            + "\"suites\":[{\"id\":\"basicos\",\"status\":\"COMPLETED\",\"discovered\":["
            + "{\"class_name\":\"ej4.BasicTest\",\"method_name\":\"a\"}]}],"
            + "\"tests\":[{\"suite\":\"basicos\",\"class_name\":\"ej4.BasicTest\","
            + "\"method_name\":\"a\",\"tags\":[],\"status\":\"PASSED\"}]}";

    @LocalServerPort
    private int port;

    @Value("${local.management.port:${local.server.port}}")
    private int managementPort;

    @Autowired
    private ReceiveGradingResult receive;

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
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
    }

    @Test
    void prometheusExposesLatencyMetricsAndIncrementsOnJobCompletion() throws Exception {
        final HttpResponse<String> initialScrape = scrapePrometheus();
        assertThat(initialScrape.statusCode()).isEqualTo(200);
        final String initialBody = initialScrape.body();

        assertThat(initialBody).contains("grading_jobs_queue_duration_seconds");
        assertThat(initialBody).contains("grading_jobs_execution_duration_seconds");
        assertThat(initialBody).contains("status=\"COMPLETED\"");

        final long jobId = insertRunningJob();
        receive.receive(jobId, RUN, RESULT);

        final HttpResponse<String> afterScrape = scrapePrometheus();
        assertThat(afterScrape.statusCode()).isEqualTo(200);
        final String afterBody = afterScrape.body();

        final Pattern queueCountPattern = Pattern.compile(
                "grading_jobs_queue_duration_seconds_count\\{[^}]*status=\"COMPLETED\"[^}]*\\}\\s+([1-9]\\d*(\\.\\d+)?)");
        final Pattern execCountPattern = Pattern.compile(
                "grading_jobs_execution_duration_seconds_count\\{[^}]*status=\"COMPLETED\"[^}]*\\}\\s+([1-9]\\d*(\\.\\d+)?)");

        assertThat(queueCountPattern.matcher(afterBody).find())
                .as("Prometheus output should contain incremented queue duration count")
                .isTrue();
        assertThat(execCountPattern.matcher(afterBody).find())
                .as("Prometheus output should contain incremented execution duration count")
                .isTrue();

        assertThat(afterBody).contains("grading_jobs_queue_duration_seconds_sum");
        assertThat(afterBody).contains("grading_jobs_execution_duration_seconds_sum");
    }

    private HttpResponse<String> scrapePrometheus() throws Exception {
        final HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + managementPort + "/actuator/prometheus"))
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private long insertRunningJob() {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, 'QUEUED')",
                executionId, "key-" + executionId);
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, claimed_run_id, "
                        + "claimed_run_attempt, claimed_at, grading_config, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'attempt-1', 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', 'RUNNING', ?, 1, now() - INTERVAL '5 seconds', ?::jsonb, 1)",
                executionId, SHA, SHA, RUN, CONFIG);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class, executionId);
    }
}
