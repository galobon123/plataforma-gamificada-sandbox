package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.adapter.controller.RawHttpExchange.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-3.1-T5 transport rules of the result route over a raw socket against
 * the embedded Tomcat (test-only {@code server.tomcat.connection-timeout=2s}).
 * Every case leaves the job RUNNING. Case (d) asserts the status only: the
 * advice runs, but Tomcat replaces the body of a request in error state.
 *
 * <p>Tomcat answers a negative or non-numeric Content-Length itself, as
 * {@code text/html}, before the app: those cases assert the status only.
 * Residual risk, by design not solved in app logic: a body shorter than its
 * Content-Length on a connection that stays open blocks the request thread
 * until the connector timeout (60s by default); the mitigation is nginx
 * buffering plus that timeout, documented in E3. The matching case (e) is
 * a tolerance check: no success, bounded by the 5s client timeout.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "server.tomcat.connection-timeout=2s")
@ActiveProfiles("test")
@Import(GradingAgentRoutesIntegrationTest.StubConfig.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingResultTransportIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String BASE = "/api/sandbox/public/grading-jobs/";
    /** Over the 1 MiB result cap of the test properties, under the 2 MiB swallow size. */
    private static final int OVER_CAP_WITHIN_SWALLOW = 1_572_864;
    private static final String SHA ="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
            + "\"image\":\"ghcr.io/x/y@sha256:" + "b".repeat(64) + "\","
            + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
            + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";

    @LocalServerPort
    private int port;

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
    void cleanTables() {
        jdbcTemplate.update("DELETE FROM outbox_messages");
        jdbcTemplate.update("DELETE FROM grading_job");
        jdbcTemplate.update("DELETE FROM executions");
    }

    @Test
    @DisplayName("(a) Chunked sin Content-Length responde 400 SANDBOX_RESULT_LENGTH_REQUIRED")
    void chunkedWithoutLengthIsRejected() throws Exception {
        final long jobId = insertRunningJob();
        final String json = "{\"job_id\":\"" + jobId + "\"}";

        final Response response = RawHttpExchange.exchange(port, head(jobId, "Transfer-Encoding: chunked"),
                Integer.toHexString(json.length()) + "\r\n" + json + "\r\n0\r\n\r\n", false);

        assertThat(response.timedOut()).isFalse();
        assertThat(response.status()).isEqualTo(400);
        assertThat(response.body()).contains("\"code\":\"SANDBOX_RESULT_LENGTH_REQUIRED\"");
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("(b) Content-Length negativo: 400 de Tomcat (solo status)")
    void negativeContentLengthIsRejectedByTomcat() throws Exception {
        final long jobId = insertRunningJob();

        final Response response = RawHttpExchange.exchange(port, head(jobId, "Content-Length: -5"), "", false);

        assertThat(response.timedOut()).isFalse();
        assertThat(response.status()).isEqualTo(400);
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("(c) Content-Length no numerico: 400 de Tomcat (solo status)")
    void nonNumericContentLengthIsRejectedByTomcat() throws Exception {
        final long jobId = insertRunningJob();

        final Response response = RawHttpExchange.exchange(port, head(jobId, "Content-Length: abc"), "", false);

        assertThat(response.timedOut()).isFalse();
        assertThat(response.status()).isEqualTo(400);
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("(d) Body mas corto que el Content-Length con half-close: 400 y el job sigue RUNNING")
    void shortBodyWithHalfCloseIsIncomplete() throws Exception {
        final long jobId = insertRunningJob();

        final Response response = RawHttpExchange.exchange(port, head(jobId, "Content-Length: 500"),
                "{\"job_id\":\"" + jobId + "\"", true);

        // The advice runs (SANDBOX_RESULT_BODY_INCOMPLETE, covered by the unit tests) but
        // Tomcat has the request in error state and answers with the Boot error
        // body, so only the status is part of the contract here.
        assertThat(response.timedOut()).isFalse();
        assertThat(response.status()).isEqualTo(400);
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("(e) Body corto con el socket abierto: nunca un exito y vuelve antes del timeout del cliente")
    void shortBodyWithOpenSocketNeverSucceeds() throws Exception {
        final long jobId = insertRunningJob();

        final Response response = RawHttpExchange.exchange(port, head(jobId, "Content-Length: 500"),
                "{\"job_id\":\"" + jobId + "\"", false);

        assertThat(response.elapsedMs()).isLessThan(RawHttpExchange.SO_TIMEOUT_MS + 1_000L);
        if (!response.timedOut()) {
            assertThat(response.status()).isGreaterThanOrEqualTo(400);
        }
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("(f) Body sobre el tope pero dentro del max-swallow-size: el agente lee el 413 SANDBOX_RESULT_TOO_LARGE")
    void oversizedBodyWithinTheSwallowSizeStillDeliversTheTooLarge() throws Exception {
        final long jobId = insertRunningJob();
        final String body = "x".repeat(OVER_CAP_WITHIN_SWALLOW);

        // HU-3.1-T10: Tomcat always closes after a 413, but first drains the
        // ignored body up to max-swallow-size, so the client finishes writing
        // and reads the answer instead of a reset.
        final Response response = RawHttpExchange.exchange(port,
                head(jobId, "Content-Length: " + body.length()), body, false);

        assertThat(response.timedOut()).isFalse();
        assertThat(response.status()).isEqualTo(413);
        assertThat(response.body()).contains("\"code\":\"SANDBOX_RESULT_TOO_LARGE\"");
        assertThat(response.headers().toLowerCase(java.util.Locale.ROOT)).contains("connection: close");
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    private String head(final long jobId, final String lengthHeader) {
        return "POST " + BASE + jobId + "/result HTTP/1.1\r\n"
                + "Host: localhost:" + port + "\r\n"
                + "Authorization: Bearer run-1\r\n"
                + "Content-Type: application/json\r\n"
                + lengthHeader + "\r\n"
                + "Connection: close\r\n";
    }

    private String stateOf(final long jobId) {
        return jdbcTemplate.queryForObject("SELECT state FROM grading_job WHERE job_id = ?", String.class, jobId);
    }

    private long insertRunningJob() {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, 'QUEUED')",
                executionId, "key-" + executionId);
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, grading_config, "
                        + "source_tarball, tests_tarball, claimed_run_id, claimed_run_attempt, "
                        + "claimed_at, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', 'RUNNING', CAST(? AS jsonb), ?, ?, 'run-1', 1, now(), 1)",
                executionId, "attempt-" + executionId, SHA, SHA, CONFIG, new byte[] {1}, new byte[] {2});
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class, executionId);
    }
}
