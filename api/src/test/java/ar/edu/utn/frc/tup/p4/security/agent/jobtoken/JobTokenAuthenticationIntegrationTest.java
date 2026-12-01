package ar.edu.utn.frc.tup.p4.security.agent.jobtoken;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenTestSupport.key;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The per-job token through the whole agent chain over PostgreSQL: issued,
 * consumed by the first 200 of the manifest, refused on a second claim, and
 * still accepted by the follow-up routes of the same job. Subclasses repeat
 * it with another run identity resolver.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.security.agent-job-token.enabled=true",
    "app.security.agent-job-token.active-key-id=k1"})
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public class JobTokenAuthenticationIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String BASE = "/api/sandbox/public/grading-jobs/";
    private static final String SHA = "a".repeat(40);
    private static final String CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
            + "\"image\":\"ghcr.io/x/y@sha256:" + "b".repeat(64) + "\","
            + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
            + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";
    private static final String RESULT_TAIL = "\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"},"
            + "\"suites\":[{\"id\":\"basicos\",\"status\":\"COMPLETED\",\"discovered\":["
            + "{\"class_name\":\"ej4.BasicTest\",\"method_name\":\"a\"}]}],"
            + "\"tests\":[{\"suite\":\"basicos\",\"class_name\":\"ej4.BasicTest\","
            + "\"method_name\":\"a\",\"tags\":[],\"status\":\"PASSED\"}]}";

    @LocalServerPort
    private int port;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected JobTokenIssuer issuer;

    private final HttpClient client = HttpClient.newHttpClient();

    @DynamicPropertySource
    static void properties(final DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.datasource.driverClassName", () -> "org.postgresql.Driver");
        registry.add("spring.jpa.database-platform", () -> "org.hibernate.dialect.PostgreSQLDialect");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "validate");
        registry.add("spring.jpa.defer-datasource-initialization", () -> "false");
        registry.add("app.security.agent-job-token.keys", () -> "k1:" + key('a', 32));
        registry.add("app.security.agent-job-token.purge-delay-ms", () -> "3600000");
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM agent_job_token");
        jdbc.update("DELETE FROM outbox_messages");
        jdbc.update("DELETE FROM grading_job");
        jdbc.update("DELETE FROM executions");
    }

    @Test
    void theFirstManifestClaimsAndConsumesTheTokenAndTheFollowUpRoutesStillWork() throws Exception {
        final long jobId = insertJob("DISPATCHED");
        final String token = issuer.issue(jobId).value();

        final HttpResponse<String> first = get(BASE + jobId + "/manifest", token);
        final HttpResponse<String> second = get(BASE + jobId + "/manifest", token);

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(second.statusCode()).isEqualTo(401);
        assertThat(second.body()).contains("\"code\":\"SANDBOX_TOKEN_ALREADY_USED\"").doesNotContain(token);
        assertThat(jdbc.queryForObject("SELECT claimed_run_id FROM grading_job WHERE job_id = ?",
                String.class, jobId)).isEqualTo(expectedRunId(jobId));
        assertThat(get(BASE + jobId + "/source.tar", token).statusCode()).isEqualTo(200);
        assertThat(get(BASE + jobId + "/tests.tar", token).statusCode()).isEqualTo(200);
        assertThat(post(BASE + jobId + "/result", token, "{\"job_id\":\"" + jobId + "\"," + RESULT_TAIL)
                .statusCode()).isEqualTo(204);
    }

    @Test
    void aHeadOfTheManifestConsumesTheTokenAndAUsedTokenIsRejectedOnHead() throws Exception {
        final long jobId = insertJob("DISPATCHED");
        final String token = issuer.issue(jobId).value();

        final HttpResponse<String> first = head(BASE + jobId + "/manifest", token);
        final HttpResponse<String> second = head(BASE + jobId + "/manifest", token);
        final HttpResponse<String> getAfter = get(BASE + jobId + "/manifest", token);

        assertThat(first.statusCode()).isEqualTo(200);
        assertThat(second.statusCode()).isEqualTo(401);
        assertThat(getAfter.statusCode()).isEqualTo(401);
        assertThat(getAfter.body()).contains("\"code\":\"SANDBOX_TOKEN_ALREADY_USED\"");
    }

    @Test
    void aHeadOnAUsedTokenIsRejectedWithAlreadyUsed() throws Exception {
        final long jobId = insertJob("DISPATCHED");
        final String token = issuer.issue(jobId).value();
        assertThat(get(BASE + jobId + "/manifest", token).statusCode()).isEqualTo(200);

        final HttpResponse<String> head = head(BASE + jobId + "/manifest", token);

        assertThat(head.statusCode()).isEqualTo(401);
    }

    @Test
    void theTokenOfOneJobDoesNotOpenAnotherJob() throws Exception {
        final long jobA = insertJob("DISPATCHED");
        final long jobB = insertJob("DISPATCHED");
        final String tokenA = issuer.issue(jobA).value();

        final HttpResponse<String> response = get(BASE + jobB + "/manifest", tokenA);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("\"code\":\"SANDBOX_INVALID_TOKEN\"");
        assertThat(jdbc.queryForObject("SELECT claimed_run_id FROM grading_job WHERE job_id = ?",
                String.class, jobB)).isNull();
    }

    @Test
    void aNotReadyConflictDoesNotSpendTheToken() throws Exception {
        final long jobId = insertJob("PENDING");
        final String token = issuer.issue(jobId).value();

        final HttpResponse<String> notReady = get(BASE + jobId + "/manifest", token);
        jdbc.update("UPDATE grading_job SET state = 'DISPATCHED' WHERE job_id = ?", jobId);
        final HttpResponse<String> retry = get(BASE + jobId + "/manifest", token);

        assertThat(notReady.statusCode()).isEqualTo(409);
        assertThat(notReady.body()).contains("\"code\":\"JOB_NOT_READY\"");
        assertThat(retry.statusCode()).isEqualTo(200);
    }

    @Test
    void concurrentManifestClaimsWithTheSameTokenHaveExactlyOneWinner() throws Exception {
        final long jobId = insertJob("DISPATCHED");
        final String token = issuer.issue(jobId).value();
        final CountDownLatch start = new CountDownLatch(1);
        final ExecutorService pool = Executors.newFixedThreadPool(2);

        try {
            final Future<HttpResponse<String>> first = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return get(BASE + jobId + "/manifest", token);
            });
            final Future<HttpResponse<String>> second = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return get(BASE + jobId + "/manifest", token);
            });
            start.countDown();
            final List<HttpResponse<String>> responses = List.of(
                    first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS));

            assertThat(responses).filteredOn(response -> response.statusCode() == 200).hasSize(1);
            assertThat(responses).filteredOn(response -> response.statusCode() == 401).hasSize(1);
            assertThat(responses.stream().filter(response -> response.statusCode() == 401).findFirst().orElseThrow()
                    .body()).contains("\"code\":\"SANDBOX_TOKEN_ALREADY_USED\"").doesNotContain(token);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agent_job_token "
                    + "WHERE job_id = ? AND used_at IS NOT NULL", Integer.class, jobId)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    /** @return the run identity the first claim of the job stores */
    protected String expectedRunId(final long jobId) {
        return "jenkins:job-" + jobId;
    }

    protected long insertJob(final String state) {
        final UUID executionId = UUID.randomUUID();
        jdbc.update("INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, 'QUEUED')",
                executionId, "key-" + executionId);
        jdbc.update("INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                + "tests_repo, tests_sha, tests_path, profile_id, state, grading_config, "
                + "source_tarball, tests_tarball, executor_kind, pipeline_target_id) "
                + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                + "'java21-junit', ?, CAST(? AS jsonb), ?, ?, 'JENKINS', 1)",
                executionId, "attempt-" + executionId, SHA, SHA, state, CONFIG, new byte[] {1, 2}, new byte[] {3});
        return jdbc.queryForObject("SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class, executionId);
    }

    protected HttpResponse<String> get(final String path, final String token) throws Exception {
        return client.send(builder(path, token).GET().build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> head(final String path, final String token) throws Exception {
        return client.send(builder(path, token).method("HEAD", HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> post(final String path, final String token, final String body) throws Exception {
        return client.send(builder(path, token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpRequest.Builder builder(final String path, final String token) {
        return HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + path))
                .header("Authorization", "Bearer " + token);
    }
}
