package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.domain.DispatchReceipt;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.AgentRunIdentityResolver;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenAuthenticationIntegrationTest;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With Jenkins enabled the run identity is the build: the dispatch against a
 * simulated Jenkins stores {@code jenkins:team/grade#7}, the per-job token claims as
 * that same run, and a token resolved to another build loses the claim. The
 * inherited tests repeat the token flow with this resolver.
 */
class JenkinsRunIdentityIntegrationTest extends JobTokenAuthenticationIntegrationTest {

    private static final String JOBS = "/api/sandbox/public/grading-jobs/";

    private static final HttpServer JENKINS = jenkins();
    private static final AtomicReference<String> SENT_TOKEN = new AtomicReference<>();

    /** Destination argument of the target-based port; the dispatch resolves its endpoint from it. */
    private static final PipelineTarget TARGET = new PipelineTarget(
            1L, "jenkins", PipelineTargetKind.JENKINS, "org/tests", "team/grade", "main",
            "http://127.0.0.1:" + JENKINS.getAddress().getPort(), "env:JENKINS_API_TOKEN",
            null, null, true, false, null, null, "test");

    @Autowired
    private AgentRunIdentityResolver resolver;

    @Autowired
    private JenkinsGrader grader;

    @DynamicPropertySource
    static void jenkinsProperties(final DynamicPropertyRegistry registry) {
        registry.add("app.jenkins.enabled", () -> "true");
        registry.add("app.jenkins.base-url", () -> "http://127.0.0.1:" + JENKINS.getAddress().getPort());
        registry.add("app.jenkins.allow-insecure-http", () -> "true");
        registry.add("app.jenkins.user", () -> "bot");
        registry.add("app.jenkins.api-token", () -> "api-token");
        // Credencial por destino (HU-10.2): el dispatch con target resuelve
        // env:JENKINS_API_TOKEN del environment, en formato <user>:<api-token>.
        registry.add("JENKINS_API_TOKEN", () -> "bot:api-token");
    }

    // Answers the trigger with queue item 77, which has already started as build 7.
    private static HttpServer jenkins() {
        try {
            final HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                final String path = exchange.getRequestURI().getPath();
                if (path.endsWith("/job/grade/buildWithParameters")
                        || path.endsWith("/job/team/job/grade/buildWithParameters")) {
                    final String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                    SENT_TOKEN.set(URLDecoder.decode(form.replaceAll(".*GRADER_JOB_TOKEN=", ""),
                            StandardCharsets.UTF_8));
                    exchange.getResponseHeaders().add("Location", "http://127.0.0.1:"
                            + JENKINS.getAddress().getPort() + "/queue/item/77/");
                    answer(exchange, 201, "");
                } else if ("/queue/item/77/api/json".equals(path)) {
                    answer(exchange, 200, "{\"cancelled\":false,\"executable\":{\"number\":7}}");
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
    void cleanDispatches() {
        jdbc.update("DELETE FROM jenkins_dispatches");
    }

    @Override
    protected String expectedRunId(final long jobId) {
        return "jenkins:grade#5";
    }

    // The inherited tests see a job whose Jenkins build is number 5.
    @Override
    protected long insertJob(final String state) {
        final long jobId = super.insertJob(state);
        storeBuild(jobId, 5);
        return jobId;
    }

    private void storeBuild(final long jobId, final int build) {
        jdbc.update("INSERT INTO jenkins_dispatches (job_id, base_url, jenkins_job, queue_item_id, build_number)"
                + " VALUES (?, 'http://127.0.0.1:" + JENKINS.getAddress().getPort() + "', 'grade', 77, ?)",
                jobId, build);
    }

    @Test
    void theJenkinsResolverReplacesTheDefaultOne() {
        assertThat(resolver).isInstanceOf(JenkinsRunIdentityResolver.class);
    }

    @Test
    void aDispatchedBuildIsClaimedByItsOwnRunIdentity() throws Exception {
        final long jobId = super.insertJob("DISPATCHED");
        final DispatchReceipt receipt = grader.dispatch(GradingJob.pending(jobId, UUID.randomUUID()), TARGET);
        jdbc.update("UPDATE grading_job SET workflow_run_id = ? WHERE job_id = ?", receipt.workflowRunId(), jobId);

        final HttpResponse<String> manifest = get(JOBS + jobId + "/manifest", SENT_TOKEN.get());

        assertThat(receipt.workflowRunId()).isEqualTo("jenkins:team/grade#7");
        assertThat(manifest.statusCode()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT claimed_run_id FROM grading_job WHERE job_id = ?",
                String.class, jobId)).isEqualTo("jenkins:team/grade#7");
    }

    // The stored run is the one the default resolver would produce, so only the
    // build identity (jenkins:grade#8) makes the claim fail.
    @Test
    void anAgentOfAnotherBuildLosesTheClaim() throws Exception {
        final long jobId = super.insertJob("DISPATCHED");
        jdbc.update("UPDATE grading_job SET workflow_run_id = ? WHERE job_id = ?", "jenkins:job-" + jobId, jobId);
        storeBuild(jobId, 8);

        final HttpResponse<String> manifest = get(JOBS + jobId + "/manifest", issuer.issue(jobId).value());

        assertThat(manifest.statusCode()).isEqualTo(409);
        assertThat(manifest.body()).contains("\"code\":\"SANDBOX_JOB_ALREADY_CLAIMED\"");
        assertThat(jdbc.queryForObject("SELECT state FROM grading_job WHERE job_id = ?",
                String.class, jobId)).isEqualTo("DISPATCHED");
    }
}
