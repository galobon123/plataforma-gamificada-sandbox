package ar.edu.utn.frc.tup.p4.grading.adapter.controller;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.security.agent.AgentAuthenticator;
import ar.edu.utn.frc.tup.p4.security.agent.AgentIdentity;
import ar.edu.utn.frc.tup.p4.security.agent.oidc.InvalidTokenException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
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
import java.sql.Timestamp;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-3.1-T2 end to end: the four agent routes through the real agent security
 * chain (stub authenticator) over PostgreSQL. The run id comes from the token
 * principal, never from a header.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(GradingAgentRoutesIntegrationTest.StubConfig.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class GradingAgentRoutesIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String BASE = "/api/sandbox/public/grading-jobs/";
    private static final String SHA = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    /** Mirrors {@code app.grading.max-result-bytes} of the test properties. */
    private static final int MAX_RESULT_BYTES = 1_048_576;
    private static final byte[] SOURCE ={1, 2, 3, 4, 5};
    private static final byte[] TESTS = {9, 8, 7};

    private static final String CONFIG = "{\"schemaVersion\":1,\"profile\":\"java21-junit\","
            + "\"image\":\"ghcr.io/x/y@sha256:" + "b".repeat(64) + "\","
            + "\"suites\":[{\"id\":\"basicos\",\"name\":\"Basicos\",\"points\":100,"
            + "\"select\":{\"classes\":[\"ej4.BasicTest\"]},\"scoring\":\"proportional\"}]}";

    private static final String RESULT_TAIL = "\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"},"
            + "\"suites\":[{\"id\":\"basicos\",\"status\":\"COMPLETED\",\"discovered\":["
            + "{\"class_name\":\"ej4.BasicTest\",\"method_name\":\"a\"}]}],"
            + "\"tests\":[{\"suite\":\"basicos\",\"class_name\":\"ej4.BasicTest\","
            + "\"method_name\":\"a\",\"tags\":[],\"status\":\"PASSED\"}]}";

    private static String resultFor(final long jobId) {
        return "{\"job_id\":\"" + jobId + "\"," + RESULT_TAIL;
    }

    @LocalServerPort
    private int port;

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
    @DisplayName("Un id que pasa \\d+ pero no entra en un long responde 400 VALIDATION_ERROR, no 500")
    void overflowingJobIdIsAValidationErrorNotAServerError() throws Exception {
        final HttpResponse<byte[]> response = send("GET", BASE + "99999999999999999999/manifest", "Bearer run-1", null);

        final String body = new String(response.body(), StandardCharsets.UTF_8);
        assertThat(response.statusCode()).as(body).isEqualTo(400);
        assertThat(body).contains("\"code\":\"VALIDATION_ERROR\"")
                .contains("\"field\":\"id\"", "\"code\":\"VALIDATION_INVALID_FORMAT\"");
    }

    @Test
    @DisplayName("El manifest reclama el job con el run del token y ignora los headers X-*")
    void manifestClaimsTheJobForTheRunOfTheToken() throws Exception {
        final long jobId = insertJob("DISPATCHED", CONFIG);

        final HttpResponse<byte[]> response = send("GET", BASE + jobId + "/manifest", "Bearer run-1", null,
                "X-Run-Id", "spoofed", "X-Run-Attempt", "99");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(text(response)).contains("\"schema_version\":1").contains("\"job_id\":\"" + jobId + "\"");
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
        assertThat(claimedRunId(jobId)).isEqualTo("run-1");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT claimed_run_attempt FROM grading_job WHERE job_id = ?", Integer.class, jobId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT claimed_at FROM grading_job WHERE job_id = ?", Timestamp.class, jobId)).isNotNull();
    }

    @Test
    @DisplayName("Repetir el manifest desde la misma corrida responde 200")
    void theSameRunRepeatingGetsOk() throws Exception {
        final long jobId = insertJob("DISPATCHED", CONFIG);
        final HttpResponse<byte[]> first = send("GET", BASE + jobId + "/manifest", "Bearer run-1", null);

        final HttpResponse<byte[]> again = send("GET", BASE + jobId + "/manifest", "Bearer run-1", null);

        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(text(again)).isEqualTo(text(first));
    }

    @Test
    @DisplayName("Otra corrida recibe 409 SANDBOX_JOB_ALREADY_CLAIMED")
    void anotherRunGetsConflict() throws Exception {
        final long jobId = insertJob("DISPATCHED", CONFIG);
        send("GET", BASE + jobId + "/manifest", "Bearer run-1", null);

        final HttpResponse<byte[]> response = send("GET", BASE + jobId + "/manifest", "Bearer run-2", null);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(text(response)).contains("\"code\":\"SANDBOX_JOB_ALREADY_CLAIMED\"").doesNotContain("run-1");
        assertThat(claimedRunId(jobId)).isEqualTo("run-1");
    }

    @Test
    @DisplayName("Un manifest PENDING responde 409 JOB_NOT_READY (reintentable), no 500, y no cambia")
    void pendingManifestIsConflictNotReadyNotServerError() throws Exception {
        final long jobId = insertJob("PENDING", CONFIG);

        final HttpResponse<byte[]> response = send("GET", BASE + jobId + "/manifest", "Bearer run-1", null);

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(text(response)).contains("\"code\":\"JOB_NOT_READY\"").doesNotContain("run-1");
        assertThat(stateOf(jobId)).isEqualTo("PENDING");
        assertThat(claimedRunId(jobId)).isNull();
    }

    @Test
    @DisplayName("Un manifest terminal responde 409 SANDBOX_JOB_NOT_SERVABLE aunque lo haya reclamado la misma corrida")
    void terminalManifestIsConflictNotServable() throws Exception {
        final long jobId = insertJob("DISPATCHED", CONFIG);
        send("GET", BASE + jobId + "/manifest", "Bearer run-1", null);
        jdbcTemplate.update("UPDATE grading_job SET state = 'COMPLETED' WHERE job_id = ?", jobId);

        final HttpResponse<byte[]> sameRun = send("GET", BASE + jobId + "/manifest", "Bearer run-1", null);
        final HttpResponse<byte[]> otherRun = send("GET", BASE + jobId + "/manifest", "Bearer run-2", null);

        for (HttpResponse<byte[]> response : java.util.List.of(sameRun, otherRun)) {
            assertThat(response.statusCode()).isEqualTo(409);
            assertThat(text(response)).contains("\"code\":\"SANDBOX_JOB_NOT_SERVABLE\"").doesNotContain("run-1");
        }
        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("Un job PENDING o terminal reclamado por run-1 no sirve tarballs (404)")
    void pendingOrTerminalClaimedJobsServeNoTarballs() throws Exception {
        final long pending = insertJob("PENDING", CONFIG);
        final long terminal = insertJob("DISPATCHED", CONFIG);
        send("GET", BASE + terminal + "/manifest", "Bearer run-1", null);
        jdbcTemplate.update("UPDATE grading_job SET state = 'COMPLETED' WHERE job_id = ?", terminal);
        jdbcTemplate.update("UPDATE grading_job SET claimed_run_id = 'run-1' WHERE job_id = ?", pending);

        for (long jobId : new long[] {pending, terminal}) {
            for (String route : new String[] {"/source.tar", "/tests.tar"}) {
                final HttpResponse<byte[]> response = send("GET", BASE + jobId + route, "Bearer run-1", null);
                assertThat(response.statusCode()).isEqualTo(404);
                assertThat(text(response)).contains("\"code\":\"SANDBOX_GRADING_JOB_NOT_FOUND\"");
            }
        }
    }

    @Test
    @DisplayName("Un job inexistente responde 404")
    void missingJobIsNotFound() throws Exception {
        final HttpResponse<byte[]> response = send("GET", BASE + "999999/manifest", "Bearer run-1", null);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(text(response)).contains("\"code\":\"SANDBOX_GRADING_JOB_NOT_FOUND\"");
    }

    @Test
    @DisplayName("Un manifest no disponible responde 500 generico y el job sigue DISPATCHED")
    void unavailableManifestIsGenericServerError() throws Exception {
        final long jobId = insertJob("DISPATCHED", null);

        final HttpResponse<byte[]> response = send("GET", BASE + jobId + "/manifest", "Bearer run-1", null);

        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(text(response)).contains("\"code\":\"SANDBOX_MANIFEST_UNAVAILABLE\"")
                .contains("The grading job cannot be graded.");
        assertThat(stateOf(jobId)).isEqualTo("DISPATCHED");
        assertThat(claimedRunId(jobId)).isNull();
    }

    @Test
    @DisplayName("La corrida que reclamo descarga source.tar y tests.tar; otra corrida recibe 404 sin bytes")
    void tarballsAreServedOnlyToTheClaimingRun() throws Exception {
        final long jobId = insertJob("DISPATCHED", CONFIG);
        send("GET", BASE + jobId + "/manifest", "Bearer run-1", null);

        final HttpResponse<byte[]> intruderSource = send("GET", BASE + jobId + "/source.tar", "Bearer run-2", null);
        final HttpResponse<byte[]> intruderTests = send("GET", BASE + jobId + "/tests.tar", "Bearer run-2", null);
        assertThat(intruderSource.statusCode()).isEqualTo(404);
        assertThat(intruderTests.statusCode()).isEqualTo(404);
        assertThat(text(intruderSource)).contains("\"code\":\"SANDBOX_GRADING_JOB_NOT_FOUND\"").doesNotContain("run-1");
        assertThat(intruderSource.body()).isNotEqualTo(SOURCE);
        assertThat(intruderTests.body()).isNotEqualTo(TESTS);
        assertThat(claimedRunId(jobId)).isEqualTo("run-1");

        final HttpResponse<byte[]> source = send("GET", BASE + jobId + "/source.tar", "Bearer run-1", null);
        final HttpResponse<byte[]> tests = send("GET", BASE + jobId + "/tests.tar", "Bearer run-1", null);

        assertThat(source.statusCode()).isEqualTo(200);
        assertThat(source.body()).isEqualTo(SOURCE);
        assertThat(source.headers().firstValue("Content-Type")).contains("application/x-tar");
        assertThat(tests.statusCode()).isEqualTo(200);
        assertThat(tests.body()).isEqualTo(TESTS);
    }

    @Test
    @DisplayName("Un job DISPATCHED sin reclamar o terminal no sirve tarballs (404) y no cambia")
    void unclaimedOrTerminalJobsServeNoTarballs() throws Exception {
        final long dispatched = insertJob("DISPATCHED", CONFIG);
        final long completed = insertJob("COMPLETED", CONFIG);

        for (long jobId : new long[] {dispatched, completed}) {
            for (String route : new String[] {"/source.tar", "/tests.tar"}) {
                final HttpResponse<byte[]> response = send("GET", BASE + jobId + route, "Bearer run-1", null);
                assertThat(response.statusCode()).isEqualTo(404);
                assertThat(text(response)).contains("\"code\":\"SANDBOX_GRADING_JOB_NOT_FOUND\"");
            }
        }
        assertThat(stateOf(dispatched)).isEqualTo("DISPATCHED");
        assertThat(claimedRunId(dispatched)).isNull();
        assertThat(stateOf(completed)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("El result de la corrida que reclamo responde 204")
    void resultFromTheClaimingRunIsNoContent() throws Exception {
        final long jobId = insertJob("DISPATCHED", CONFIG);
        send("GET", BASE + jobId + "/manifest", "Bearer run-1", null);

        final HttpResponse<byte[]> response = send("POST", BASE + jobId + "/result", "Bearer run-1", resultFor(jobId));

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("El result de otra corrida responde 409 SANDBOX_STALE_CLAIM")
    void resultFromAnotherRunIsStale() throws Exception {
        final long jobId = insertJob("DISPATCHED", CONFIG);
        send("GET", BASE + jobId + "/manifest", "Bearer run-1", null);

        final HttpResponse<byte[]> response = send("POST", BASE + jobId + "/result", "Bearer run-2", resultFor(jobId));

        assertThat(response.statusCode()).isEqualTo(409);
        assertThat(text(response)).contains("\"code\":\"SANDBOX_STALE_CLAIM\"");
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("Un result de exactamente max-result-bytes (relleno) responde 204")
    void resultWithContentLengthEqualToTheMaxIsAccepted() throws Exception {
        final long jobId = insertRunningJob("run-1");
        final String body = paddedTo(jobId, MAX_RESULT_BYTES);
        assertThat(body.getBytes(StandardCharsets.UTF_8)).hasSize(MAX_RESULT_BYTES);

        final HttpResponse<byte[]> response = send("POST", BASE + jobId + "/result", "Bearer run-1", body);

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("Un result de max-result-bytes + 1 responde 413 SANDBOX_RESULT_TOO_LARGE y el job sigue RUNNING")
    void resultOverTheMaxIsPayloadTooLarge() throws Exception {
        final long jobId = insertRunningJob("run-1");

        final HttpResponse<byte[]> response = send("POST", BASE + jobId + "/result", "Bearer run-1",
                paddedTo(jobId, MAX_RESULT_BYTES + 1));

        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(text(response)).contains("\"code\":\"SANDBOX_RESULT_TOO_LARGE\"");
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("Un result que no es JSON responde 400 SANDBOX_RESULT_INVALID y el job sigue RUNNING")
    void notJsonResultIsBadRequestAndStillRunning() throws Exception {
        final long jobId = insertRunningJob("run-1");

        final HttpResponse<byte[]> response = send("POST", BASE + jobId + "/result", "Bearer run-1", "not json");

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(text(response)).contains("\"code\":\"SANDBOX_RESULT_INVALID\"");
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("Un result con UTF-8 invalido responde 400 SANDBOX_RESULT_INVALID y el job sigue RUNNING")
    void invalidUtf8ResultIsBadRequestAndStillRunning() throws Exception {
        final long jobId = insertRunningJob("run-1");
        final byte[] body = {'{', '"', 'x', '"', ':', '"', (byte) 0xC3, (byte) 0x28, '"', '}'};

        final HttpResponse<byte[]> response = sendRaw(jobId, body);

        assertRejectedAsInvalidAndNothingStored(response, jobId);
    }

    @Test
    @DisplayName("Un result cuya raiz JSON no es un objeto responde 400 SANDBOX_RESULT_INVALID y el job sigue RUNNING")
    void nonObjectRootResultIsBadRequestAndStillRunning() throws Exception {
        final long jobId = insertRunningJob("run-1");

        final HttpResponse<byte[]> array = sendRaw(jobId, "[1,2]".getBytes(StandardCharsets.UTF_8));
        final HttpResponse<byte[]> string = sendRaw(jobId, "\"secret-marker-xyz\"".getBytes(StandardCharsets.UTF_8));

        assertRejectedAsInvalidAndNothingStored(array, jobId);
        assertRejectedAsInvalidAndNothingStored(string, jobId);
    }

    @Test
    @DisplayName("Un result con tokens despues del objeto JSON responde 400 SANDBOX_RESULT_INVALID y el job sigue RUNNING")
    void trailingTokensResultIsBadRequestAndStillRunning() throws Exception {
        final long jobId = insertRunningJob("run-1");

        final HttpResponse<byte[]> response = sendRaw(jobId,
                (resultFor(jobId) + "{\"secret-marker-xyz\":1}").getBytes(StandardCharsets.UTF_8));

        assertRejectedAsInvalidAndNothingStored(response, jobId);
    }

    @Test
    @DisplayName("Un job_id distinto del path responde 400 SANDBOX_RESULT_JOB_MISMATCH y el job sigue RUNNING")
    void jobIdMismatchIsBadRequestAndStillRunning() throws Exception {
        final long jobId = insertRunningJob("run-1");

        final HttpResponse<byte[]> response = send("POST", BASE + jobId + "/result", "Bearer run-1",
                resultFor(jobId + 1000));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(text(response)).contains("\"code\":\"SANDBOX_RESULT_JOB_MISMATCH\"");
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("Un result chunked (sin Content-Length) responde 400 SANDBOX_RESULT_LENGTH_REQUIRED")
    void chunkedResultWithoutContentLengthIsRejected() throws Exception {
        final long jobId = insertRunningJob("run-1");
        final HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + BASE + jobId + "/result"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer run-1")
                .POST(HttpRequest.BodyPublishers.fromPublisher(
                        HttpRequest.BodyPublishers.ofString(resultFor(jobId))))
                .build();

        final HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(text(response)).contains("\"code\":\"SANDBOX_RESULT_LENGTH_REQUIRED\"");
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("Un result malformado para un job ajeno o inexistente es 400, no 409")
    void malformedResultForAStaleJobIsBadRequestNotConflict() throws Exception {
        final long owned = insertRunningJob("run-1");

        final HttpResponse<byte[]> otherRun = send("POST", BASE + owned + "/result", "Bearer run-2", "not json");
        final HttpResponse<byte[]> unknown = send("POST", BASE + "999999/result", "Bearer run-2", "not json");

        assertThat(otherRun.statusCode()).isEqualTo(400);
        assertThat(unknown.statusCode()).isEqualTo(400);
        assertThat(stateOf(owned)).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("Un job inexistente responde 409 SANDBOX_STALE_CLAIM, igual que otra corrida")
    void unknownJobResultIsStaleClaimLikeAnotherRun() throws Exception {
        final long owned = insertRunningJob("run-1");

        final HttpResponse<byte[]> otherRun = send("POST", BASE + owned + "/result", "Bearer run-2", resultFor(owned));
        final HttpResponse<byte[]> unknown = send("POST", BASE + "999999/result", "Bearer run-2", resultFor(999999));

        assertThat(otherRun.statusCode()).isEqualTo(409);
        assertThat(unknown.statusCode()).isEqualTo(409);
        assertThat(text(unknown)).contains("\"code\":\"SANDBOX_STALE_CLAIM\"");
        assertThat(withoutIdAndInstant(text(unknown), 999_999L)).isEqualTo(withoutIdAndInstant(text(otherRun), owned));
    }

    // The job id and the instant are the only parts allowed to differ. Replaced
    // where they appear, not as bare digits: the id can also be part of the
    // timestamp (job 21 at 21:02), which made the old replace flaky.
    private static String withoutIdAndInstant(final String body, final long jobId) {
        return body.replace("/grading-jobs/" + jobId + "/", "/grading-jobs/X/")
                .replace("\"jobId\":" + jobId, "\"jobId\":X")
                .replaceAll("\"timestamp\":\"[^\"]*\"", "\"timestamp\":\"T\"");
    }

    @Test
    @DisplayName("Un result sobre un job PENDING o terminal de otra corrida responde 409 SANDBOX_STALE_CLAIM")
    void resultOnPendingOrTerminalJobIsStale() throws Exception {
        final long pending = insertJob("PENDING", CONFIG);
        final long terminal = insertRunningJob("run-1");
        jdbcTemplate.update("UPDATE grading_job SET state = 'COMPLETED' WHERE job_id = ?", terminal);

        final HttpResponse<byte[]> onPending = send("POST", BASE + pending + "/result", "Bearer run-1",
                resultFor(pending));
        final HttpResponse<byte[]> onTerminalOtherRun = send("POST", BASE + terminal + "/result", "Bearer run-2",
                resultFor(terminal));

        assertThat(onPending.statusCode()).isEqualTo(409);
        assertThat(onTerminalOtherRun.statusCode()).isEqualTo(409);
        assertThat(text(onPending)).contains("\"code\":\"SANDBOX_STALE_CLAIM\"");
        assertThat(text(onTerminalOtherRun)).contains("\"code\":\"SANDBOX_STALE_CLAIM\"");
        assertThat(stateOf(pending)).isEqualTo("PENDING");
    }

    @Test
    @DisplayName("Repetir el result de la misma corrida responde 204 y deja el resultado intacto")
    void repeatingTheResultFromTheSameRunKeepsTheStoredResult() throws Exception {
        final long jobId = insertRunningJob("run-1");
        send("POST", BASE + jobId + "/result", "Bearer run-1", resultFor(jobId));
        final String stored = storedResult(jobId);

        final HttpResponse<byte[]> again = send("POST", BASE + jobId + "/result", "Bearer run-1", resultFor(jobId));

        assertThat(again.statusCode()).isEqualTo(204);
        assertThat(storedResult(jobId)).isEqualTo(stored);
        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
    }

    @Test
    @DisplayName("Un result INFRA_ERROR responde 204: ejecucion INTERNAL_ERROR y sin nota")
    void infraErrorResultCompletesTheJobWithoutScore() throws Exception {
        final long jobId = insertRunningJob("run-1");
        final String body = "{\"job_id\":\"" + jobId + "\",\"status\":\"INFRA_ERROR\"}";

        final HttpResponse<byte[]> response = send("POST", BASE + jobId + "/result", "Bearer run-1", body);

        assertThat(response.statusCode()).isEqualTo(204);
        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT score_earned IS NULL AND score_max IS NULL FROM grading_job WHERE job_id = ?",
                Boolean.class, jobId)).isTrue();
        final String payload = jdbcTemplate.queryForObject(
                "SELECT payload::text FROM outbox_messages WHERE type = 'ExecutionCompleted'", String.class);
        assertThat(payload).contains("INTERNAL_ERROR").doesNotContain("\"score\":{");
    }

    @Test
    @DisplayName("Los problemas de result no filtran el run, el job_id recibido ni el texto del body")
    void problemBodiesLeakNeitherRunIdNorReceivedJobIdNorBodyText() throws Exception {
        final long jobId = insertRunningJob("run-1");
        final String marker = "secret-marker-xyz";
        final java.util.List<HttpResponse<byte[]>> responses = java.util.List.of(
                send("POST", BASE + jobId + "/result", "Bearer run-1", "{\"job_id\":\"424242\",\"x\":\"" + marker + "\"}"),
                send("POST", BASE + jobId + "/result", "Bearer run-1", marker),
                send("POST", BASE + jobId + "/result", "Bearer run-2", resultFor(jobId)),
                send("POST", BASE + jobId + "/result", "Bearer run-1", paddedTo(jobId, MAX_RESULT_BYTES + 1)));

        for (HttpResponse<byte[]> response : responses) {
            assertThat(response.statusCode()).isGreaterThanOrEqualTo(400);
            assertThat(text(response)).doesNotContain("run-1").doesNotContain("run-2")
                    .doesNotContain("424242").doesNotContain(marker);
        }
    }

    @Test
    @DisplayName("Dos result simultaneos validos del mismo job: uno solo se persiste")
    void concurrentResultsPersistExactlyOne() throws Exception {
        final long jobId = insertRunningJob("run-1");
        final java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(3);
        try {
            final java.util.List<java.util.concurrent.Future<Integer>> sameRun = new java.util.ArrayList<>();
            for (int i = 0; i < 2; i++) {
                sameRun.add(pool.submit(() -> {
                    start.await();
                    return send("POST", BASE + jobId + "/result", "Bearer run-1", resultFor(jobId)).statusCode();
                }));
            }
            final java.util.concurrent.Future<Integer> otherRun = pool.submit(() -> {
                start.await();
                return send("POST", BASE + jobId + "/result", "Bearer run-2", resultFor(jobId)).statusCode();
            });
            start.countDown();

            for (java.util.concurrent.Future<Integer> status : sameRun) {
                assertThat(status.get(30, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(204);
            }
            assertThat(otherRun.get(30, java.util.concurrent.TimeUnit.SECONDS)).isEqualTo(409);
        } finally {
            pool.shutdownNow();
        }
        assertThat(stateOf(jobId)).isEqualTo("COMPLETED");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM outbox_messages WHERE type = 'ExecutionCompleted'", Integer.class)).isEqualTo(1);
    }

    @Test
    @DisplayName("Sin Authorization o con un token invalido responde 401 sin material")
    void missingOrInvalidTokenIsUnauthorizedWithoutMaterial() throws Exception {
        final long jobId = insertJob("DISPATCHED", CONFIG);

        for (String route : new String[] {"/manifest", "/source.tar", "/tests.tar"}) {
            final HttpResponse<byte[]> none = send("GET", BASE + jobId + route, null, null);
            final HttpResponse<byte[]> bad = send("GET", BASE + jobId + route, "Bearer invalid", null);
            assertThat(none.statusCode()).isEqualTo(401);
            assertThat(bad.statusCode()).isEqualTo(401);
            assertThat(bad.body()).isNotEqualTo(SOURCE).isNotEqualTo(TESTS);
            assertThat(text(bad)).doesNotContain("schema_version");
        }
        assertThat(send("POST", BASE + jobId + "/result", "Bearer invalid", resultFor(jobId)).statusCode()).isEqualTo(401);
        assertThat(stateOf(jobId)).isEqualTo("DISPATCHED");
    }

    private HttpResponse<byte[]> send(final String method, final String path, final String authorization,
                                      final String body, final String... headers) throws Exception {
        final HttpRequest.Builder request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .method(method, body == null
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    /** POSTs raw bytes to the result route as run-1 (the JDK client sets Content-Length from the byte array). */
    private HttpResponse<byte[]> sendRaw(final long jobId, final byte[] body) throws Exception {
        final HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + BASE + jobId + "/result"))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer run-1")
                .POST(HttpRequest.BodyPublishers.ofByteArray(body))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private void assertRejectedAsInvalidAndNothingStored(final HttpResponse<byte[]> response, final long jobId) {
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/problem+json");
        assertThat(text(response)).contains("\"code\":\"SANDBOX_RESULT_INVALID\"").doesNotContain("secret-marker-xyz");
        assertThat(stateOf(jobId)).isEqualTo("RUNNING");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT score_earned IS NULL AND score_max IS NULL FROM grading_job WHERE job_id = ?",
                Boolean.class, jobId)).isTrue();
    }

    private static String text(final HttpResponse<byte[]> response) {
        return new String(response.body(), StandardCharsets.UTF_8);
    }

    /** A valid result for the job, padded with a string field to exactly {@code size} bytes. */
    private static String paddedTo(final long jobId, final int size) {
        final String base = resultFor(jobId);
        final String head = base.substring(0, base.length() - 1) + ",\"pad\":\"";
        final String tail = "\"}";
        return head + "p".repeat(size - head.length() - tail.length()) + tail;
    }

    private long insertRunningJob(final String runId) {
        final long jobId = insertJob("RUNNING", CONFIG);
        jdbcTemplate.update("UPDATE grading_job SET claimed_run_id = ?, claimed_run_attempt = 1, "
                + "claimed_at = now() WHERE job_id = ?", runId, jobId);
        return jobId;
    }

    private String storedResult(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT result::text FROM grading_job WHERE job_id = ?", String.class, jobId);
    }

    // The run the dispatch recorded: since issue #567 a job without one is not claimable by a GitHub run.
    private static final String DISPATCHED_RUN = "run-1";

    private long insertJob(final String state, final String config) {
        final UUID executionId = UUID.randomUUID();
        jdbcTemplate.update(
                "INSERT INTO executions (organization_id, id, profile_id, student_id, course_id, idempotency_key, status) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, 'java21-junit', 'student-1', 'course-1', ?, 'QUEUED')",
                executionId, "key-" + executionId);
        jdbcTemplate.update(
                "INSERT INTO grading_job (organization_id, execution_id, attempt_id, source_repo, source_sha, "
                        + "tests_repo, tests_sha, tests_path, profile_id, state, grading_config, "
                        + "source_tarball, tests_tarball, workflow_run_id, pipeline_target_id) "
                        + "VALUES ('11111111-1111-4111-8111-111111111111', ?, ?, 'owner/app', ?, 'owner/tests', ?, 'ej1', "
                        + "'java21-junit', ?, CAST(? AS jsonb), ?, ?, ?, 1)",
                executionId, "attempt-" + executionId, SHA, SHA, state, config, SOURCE, TESTS, DISPATCHED_RUN);
        return jdbcTemplate.queryForObject(
                "SELECT job_id FROM grading_job WHERE execution_id = ?", Long.class, executionId);
    }

    private String stateOf(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT state FROM grading_job WHERE job_id = ?", String.class, jobId);
    }

    private String claimedRunId(final long jobId) {
        return jdbcTemplate.queryForObject(
                "SELECT claimed_run_id FROM grading_job WHERE job_id = ?", String.class, jobId);
    }

    @TestConfiguration
    static class StubConfig {

        @Bean
        @Primary
        AgentAuthenticator stubAuthenticator() {
            return header -> switch (header) {
                case "Bearer run-1" -> new AgentIdentity("run-1", 1);
                case "Bearer run-2" -> new AgentIdentity("run-2", 1);
                default -> throw new InvalidTokenException("bad");
            };
        }
    }
}
