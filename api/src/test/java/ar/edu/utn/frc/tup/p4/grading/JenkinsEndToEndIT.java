package ar.edu.utn.frc.tup.p4.grading;

import ar.edu.utn.frc.tup.p4.grading.domain.DispatchReceipt;
import ar.edu.utn.frc.tup.p4.grading.domain.DispatchRecord;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.adapter.jenkins.JenkinsGrader;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingJobWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.usecase.PipelineRouter;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedEvent;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenAuthenticationIntegrationTest;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenClaims;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenCodec;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HU-5.6-T7: a submission graded through a simulated Jenkins, over PostgreSQL
 * and the real HTTP chain. The job goes {@code PENDING -> DISPATCHED ->
 * RUNNING -> COMPLETED} with the build as its run identity, and the security
 * rejections of the Jenkins path are proven over HTTP: an expired token, a
 * token of the other kind, one build per job, a cancel that stops the build
 * and a token that never reaches the logs. The inherited tests only repeat
 * the token flow against this context.
 */
class JenkinsEndToEndIT extends JobTokenAuthenticationIntegrationTest {

    private static final String JOBS = "/api/sandbox/public/grading-jobs/";
    private static final String RUN_ID = "jenkins:team/grade#7";
    private static final String STOP_PATH = "/job/team/job/grade/7/stop";
    private static final String TARGET_NAME = "jenkins-e2e";
    private static final String RESULT = "\"status\":\"COMPLETED\",\"compilation\":{\"status\":\"OK\"},"
            + "\"suites\":[{\"id\":\"basicos\",\"status\":\"COMPLETED\",\"discovered\":["
            + "{\"class_name\":\"ej4.BasicTest\",\"method_name\":\"a\"}]}],"
            + "\"tests\":[{\"suite\":\"basicos\",\"class_name\":\"ej4.BasicTest\","
            + "\"method_name\":\"a\",\"tags\":[],\"status\":\"PASSED\"}]}";

    private static final HttpServer JENKINS = jenkins();
    private static final AtomicReference<String> SENT_TOKEN = new AtomicReference<>();
    private static final AtomicInteger TRIGGERS = new AtomicInteger();
    private static final List<String> STOPS = new CopyOnWriteArrayList<>();

    @LocalServerPort
    private int serverPort;

    @Autowired
    private JenkinsGrader grader;

    @Autowired
    private PipelineTargets targets;

    // Built by hand: the bean only exists with the coordinator on, which would also grab the PENDING jobs.
    private PipelineRouter router;

    @Autowired
    private GradingJobWriter writer;

    @Autowired
    private JobTokenCodec codec;

    @Autowired
    private Clock clock;

    private final HttpClient http = HttpClient.newHttpClient();
    private final ObjectMapper mapper = new ObjectMapper();

    @DynamicPropertySource
    static void jenkinsProperties(final DynamicPropertyRegistry registry) {
        registry.add("app.jenkins.enabled", () -> "true");
        registry.add("app.jenkins.base-url", JenkinsEndToEndIT::jenkinsUrl);
        registry.add("app.jenkins.allow-insecure-http", () -> "true");
        registry.add("app.jenkins.user", () -> "bot");
        registry.add("app.jenkins.api-token", () -> "api-token");
        registry.add("JENKINS_API_TOKEN", () -> "bot:api-token");
    }

    // Answers the trigger with queue item 77, which has already started as build 7.
    private static HttpServer jenkins() {
        try {
            final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                final String path = exchange.getRequestURI().getPath();
                if (path.endsWith("/job/team/job/grade/buildWithParameters")) {
                    final String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    SENT_TOKEN.set(URLDecoder.decode(form.replaceAll(".*GRADER_JOB_TOKEN=", ""),
                            StandardCharsets.UTF_8));
                    TRIGGERS.incrementAndGet();
                    exchange.getResponseHeaders().add("Location", jenkinsUrl() + "/queue/item/77/");
                    answer(exchange, 201, "");
                } else if ("/queue/item/77/api/json".equals(path)) {
                    answer(exchange, 200, "{\"cancelled\":false,\"executable\":{\"number\":7}}");
                } else if (path.endsWith("/stop")) {
                    STOPS.add(path);
                    answer(exchange, 200, "");
                } else {
                    answer(exchange, 404, "");
                }
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String jenkinsUrl() {
        return "http://127.0.0.1:" + JENKINS.getAddress().getPort();
    }

    private static void answer(final HttpExchange exchange, final int status, final String body) throws IOException {
        final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
        exchange.close();
    }

    @AfterAll
    static void stopJenkins() {
        JENKINS.stop(0);
    }

    @BeforeEach
    void cleanJenkinsState() {
        router = new PipelineRouter(List.of(grader), targets);
        jdbc.update("DELETE FROM jenkins_dispatches");
        jdbc.update("DELETE FROM pipeline_target WHERE name = ?", TARGET_NAME);
        TRIGGERS.set(0);
        STOPS.clear();
        SENT_TOKEN.set(null);
    }

    @Test
    void aSubmissionGradedThroughJenkinsEndsCompletedWithItsScoreAndEvent() throws Exception {
        final Dispatched job = dispatchedJob();

        assertThat(column(job.id(), "state")).isEqualTo("DISPATCHED");
        assertThat(column(job.id(), "executor_kind")).isEqualTo("JENKINS");
        assertThat(column(job.id(), "workflow_run_id")).isEqualTo(RUN_ID);

        assertThat(get(JOBS + job.id() + "/manifest", job.token()).statusCode()).isEqualTo(200);
        assertThat(column(job.id(), "state")).isEqualTo("RUNNING");
        assertThat(column(job.id(), "claimed_run_id")).isEqualTo(RUN_ID).isEqualTo(job.runId());

        final HttpResponse<String> result = post(JOBS + job.id() + "/result", job.token(),
                "{\"job_id\":\"" + job.id() + "\"," + RESULT);

        assertThat(result.statusCode()).isEqualTo(204);
        assertThat(column(job.id(), "state")).isEqualTo("COMPLETED");
        assertThat(jdbc.queryForObject("SELECT score_earned FROM grading_job WHERE job_id = ?",
                java.math.BigDecimal.class, job.id())).isEqualByComparingTo("100");
        final List<String> events = jdbc.queryForList("SELECT payload::text FROM outbox_messages"
                + " WHERE aggregate_id = ? AND type = 'ExecutionCompleted'", String.class, job.executionId());
        assertThat(events).hasSize(1);
        final var data = mapper.readValue(events.get(0), ExecutionCompletedEvent.class).data();
        assertThat(data.status()).isEqualTo("COMPLETED");
        assertThat(data.score().earned()).isEqualByComparingTo("100");
    }

    @Test
    void anExpiredTokenIsRejectedAsExpiredAndTheJobIsNotClaimed() throws Exception {
        final long jobId = insertJob("DISPATCHED");
        final Instant now = clock.instant();
        final String expired = codec.sign(new JobTokenClaims(UUID.randomUUID(), jobId,
                now.minus(Duration.ofHours(2)), now.minus(Duration.ofHours(1))));

        final HttpResponse<String> manifest = get(JOBS + jobId + "/manifest", expired);

        assertThat(manifest.statusCode()).isEqualTo(401);
        assertThat(manifest.body()).contains("\"code\":\"SANDBOX_TOKEN_EXPIRED\"");
        assertThat(column(jobId, "claimed_run_id")).isNull();
        assertThat(column(jobId, "state")).isEqualTo("DISPATCHED");
    }

    @Test
    void aGithubStyleTokenSignedWithAnotherKeyIsRejectedByThePerJobAuthenticator() throws Exception {
        final Dispatched job = dispatchedJob();
        final String realPayload = decode(SENT_TOKEN.get().split("\\.")[1]);
        final String oidcPayload = "{\"iss\":\"https://token.actions.githubusercontent.com\","
                + "\"aud\":\"sandbox\",\"run_id\":\"123\",\"run_attempt\":\"1\",\"repository\":\"org/tests\","
                + "\"exp\":" + (clock.instant().getEpochSecond() + 600) + "}";
        // The routing header says "per-job" so the per-job authenticator must refuse it by itself.
        final String header = "{\"alg\":\"RS256\",\"typ\":\"sandbox-job+jwt\",\"kid\":\"k1\"}";

        final HttpResponse<String> oidcShaped = get(JOBS + job.id() + "/manifest", rsaSigned(header, oidcPayload));
        final HttpResponse<String> realClaims = get(JOBS + job.id() + "/manifest", rsaSigned(header, realPayload));

        assertThat(oidcShaped.statusCode()).isEqualTo(401);
        assertThat(oidcShaped.body()).contains("\"code\":\"SANDBOX_INVALID_TOKEN\"");
        assertThat(realClaims.statusCode()).isEqualTo(401);
        assertThat(realClaims.body()).contains("\"code\":\"SANDBOX_INVALID_TOKEN\"");
        assertThat(column(job.id(), "claimed_run_id")).isNull();
    }

    @Test
    void aPerJobTokenPresentedAsAnActionsTokenIsRejectedByTheOidcAuthenticator() throws Exception {
        final Dispatched job = dispatchedJob();
        final String[] parts = job.token().split("\\.");
        // Same payload and signature, but the header no longer says "per-job": the OIDC authenticator takes it.
        final String header = b64("{\"alg\":\"HS256\",\"typ\":\"JWT\",\"kid\":\"k1\"}");

        final HttpResponse<String> manifest = get(JOBS + job.id() + "/manifest",
                header + "." + parts[1] + "." + parts[2]);

        assertThat(manifest.statusCode()).isEqualTo(401);
        assertThat(manifest.body()).contains("\"code\":\"SANDBOX_INVALID_TOKEN\"");
        assertThat(column(job.id(), "claimed_run_id")).isNull();
        // The untouched token still opens its own job: the rejection spent nothing.
        assertThat(get(JOBS + job.id() + "/manifest", job.token()).statusCode()).isEqualTo(200);
    }

    @Test
    void twoDispatchesOfTheSameJobStartASingleBuild() {
        final long jobId = insertJob("PENDING");
        final long targetId = jenkinsTarget();
        final GradingJob job = GradingJob.pending(jobId, executionIdOf(jobId));

        final DispatchReceipt first = router.dispatch(job, targetId, null);
        final DispatchReceipt second = router.dispatch(job, targetId, null);

        assertThat(TRIGGERS).hasValue(1);
        assertThat(first.workflowRunId()).isEqualTo(RUN_ID);
        assertThat(second.workflowRunId()).isEqualTo(RUN_ID);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM agent_job_token WHERE job_id = ?",
                Integer.class, jobId)).isEqualTo(1);
    }

    @Test
    void cancellingADispatchedJobStopsItsBuildAndRevokesItsToken() throws Exception {
        final Dispatched job = dispatchedJob();

        router.cancel(job.id());

        assertThat(STOPS).containsExactly(STOP_PATH);
        final HttpResponse<String> manifest = get(JOBS + job.id() + "/manifest", job.token());
        assertThat(manifest.statusCode()).isEqualTo(401);
        assertThat(manifest.body()).contains("\"code\":\"SANDBOX_INVALID_TOKEN\"");
    }

    @Test
    void theJobTokenNeverAppearsInTheLogsOfTheFlow() throws Exception {
        final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        final Level previous = root.getLevel();
        final ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
        root.setLevel(Level.DEBUG);
        final Dispatched job;
        try {
            job = dispatchedJob();
            get(JOBS + job.id() + "/manifest", job.token());
            get(JOBS + job.id() + "/manifest", job.token());
            router.cancel(job.id());
        } finally {
            root.detachAppender(logs);
            root.setLevel(previous);
        }

        final List<String> lines = logs.list.stream().map(JenkinsEndToEndIT::render).toList();
        assertThat(job.token()).isNotBlank();
        // Not vacuous: the flow did log, including the rejection of the second claim.
        assertThat(lines).anyMatch(line -> line.contains("Agent token rejected"));
        assertThat(lines).noneMatch(line -> line.contains(job.token()));
    }

    private static String render(final ILoggingEvent event) {
        final StringBuilder text = new StringBuilder(event.getFormattedMessage());
        for (IThrowableProxy cause = event.getThrowableProxy(); cause != null; cause = cause.getCause()) {
            text.append(' ').append(cause.getMessage());
        }
        return text.toString();
    }

    /** Dispatches a fresh PENDING job through the real router and stores it as the coordinator would. */
    private Dispatched dispatchedJob() {
        final long jobId = insertJob("PENDING");
        final long targetId = jenkinsTarget();
        final UUID executionId = executionIdOf(jobId);
        final GradingJob job = GradingJob.pending(jobId, executionId);
        final DispatchReceipt receipt = router.dispatch(job, targetId, null);
        job.markDispatched(clock.instant());
        final String config = jdbc.queryForObject("SELECT CAST(grading_config AS text) FROM grading_job"
                + " WHERE job_id = ?", String.class, jobId);
        assertThat(writer.markDispatched(job, new DispatchRecord(new byte[] {1, 2}, new byte[] {3}, config,
                targetId, receipt.workflowRunId()))).isTrue();
        return new Dispatched(jobId, executionId, SENT_TOKEN.get(), receipt.workflowRunId());
    }

    private long jenkinsTarget() {
        jdbc.update("INSERT INTO pipeline_target (name, kind, repo, workflow, ref, base_url, credential_ref,"
                + " active, is_default) VALUES (?, 'JENKINS', 'org/tests', 'team/grade', 'main', ?,"
                + " 'env:JENKINS_API_TOKEN', TRUE, FALSE)", TARGET_NAME, jenkinsUrl());
        return jdbc.queryForObject("SELECT id FROM pipeline_target WHERE name = ?", Long.class, TARGET_NAME);
    }

    private UUID executionIdOf(final long jobId) {
        return jdbc.queryForObject("SELECT execution_id FROM grading_job WHERE job_id = ?", UUID.class, jobId);
    }

    private String column(final long jobId, final String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM grading_job WHERE job_id = ?", String.class, jobId);
    }

    private HttpResponse<String> post(final String path, final String token, final String body) throws Exception {
        return http.send(HttpRequest.newBuilder().uri(URI.create("http://localhost:" + serverPort + path))
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private static String rsaSigned(final String header, final String payload) throws Exception {
        // A key this API never trusted, the way GitHub signs with its own.
        final KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        final String input = b64(header) + "." + b64(payload);
        final Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(generator.generateKeyPair().getPrivate());
        signature.update(input.getBytes(StandardCharsets.UTF_8));
        return input + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(signature.sign());
    }

    private static String b64(final String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    private static String decode(final String part) {
        return new String(Base64.getUrlDecoder().decode(part), StandardCharsets.UTF_8);
    }

    private record Dispatched(long id, UUID executionId, String token, String runId) {
        @Override
        public String toString() {
            return "Dispatched{id=" + id + '}';
        }
    }
}
