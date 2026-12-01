package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JdbcJobTokenStore;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenCodec;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenIssuer;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A registered JENKINS destination receives the trigger with its own
 * credential, and a job already dispatched keeps its Jenkins when the
 * destination changes later. Jenkins is simulated at the HTTP client.
 */
class JenkinsTargetDispatchIntegrationTest extends AbstractPostgresTest {

    private static final long JOB_ID = 41L;
    private static final String FIRST = "https://first.example";
    private static final String SECOND = "https://second.example";

    /** Destination argument of the target-based port; the dispatch resolves its endpoint from it. */
    private static final PipelineTarget TARGET = new PipelineTarget(
            1L, "jenkins", PipelineTargetKind.JENKINS, "org/tests", "team/grade", "main",
            FIRST, "env:JENKINS_FIRST_TOKEN", null, null, true, false, null, null, "test");

    private static JdbcTemplate observer;
    private static JenkinsGrader grader;
    private static HttpClient http;
    private static PipelineTargets targets;

    private static DriverManagerDataSource dataSource() {
        return new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    @BeforeAll
    static void wire() {
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load().migrate();
        final DriverManagerDataSource appSource = dataSource();
        final JdbcTemplate appJdbc = new JdbcTemplate(appSource);
        final DataSourceTransactionManager txManager = new DataSourceTransactionManager(appSource);
        observer = new JdbcTemplate(dataSource());
        final String key = Base64.getEncoder().encodeToString("a".repeat(32).getBytes());
        final JobTokenProperties tokenProps = new JobTokenProperties("sandbox-service", Duration.ofMinutes(15),
                Duration.ofSeconds(30), "k1", "k1:" + key, Duration.ofHours(24),
                Duration.ofHours(1), Duration.ofMinutes(10));
        final JobTokenIssuer issuer = new JobTokenIssuer(
                new JobTokenCodec(tokenProps, new ObjectMapper(), Clock.systemUTC()),
                new JdbcJobTokenStore(appJdbc), new TransactionTemplate(txManager), tokenProps, Clock.systemUTC());
        final TransactionTemplate requiresNew = new TransactionTemplate(txManager);
        requiresNew.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        http = mock(HttpClient.class);
        targets = mock(PipelineTargets.class);
        final CredentialResolver credentials = mock(CredentialResolver.class);
        when(credentials.resolve("env:JENKINS_FIRST_TOKEN")).thenReturn("first-bot:first-token");
        when(credentials.resolve("env:JENKINS_SECOND_TOKEN")).thenReturn("second-bot:second-token");
        grader = new JenkinsGrader(new JenkinsHttp(http, new JenkinsTimeouts(Duration.ofSeconds(5),
                Duration.ofSeconds(10), Duration.ofSeconds(3), Duration.ofMillis(500), Duration.ofMinutes(3)),
                Clock::systemUTC), new PipelineTargetJenkinsEndpointResolver(targets, credentials, null),
                new JenkinsDispatchRepository(appJdbc), issuer, requiresNew);
    }

    @BeforeEach
    void clean() {
        observer.update("DELETE FROM jenkins_dispatches");
        observer.update("DELETE FROM agent_job_token");
    }

    private static PipelineTarget target(final long id, final String url, final String credential,
                                         final boolean active) {
        return new PipelineTarget(id, "jenkins-" + id, PipelineTargetKind.JENKINS, "jenkins/jenkins", "team/grade",
                "-", url, credential, null, null, active, false, null, null, null);
    }

    private static String basic(final String secret) {
        return "Basic " + Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8));
    }

    private static List<HttpRequest> jenkinsRuns(final String url) throws Exception {
        final HttpResponse<String> created = mock(HttpResponse.class);
        when(created.statusCode()).thenReturn(201);
        when(created.headers()).thenReturn(HttpHeaders.of(Map.of("Location", List.of(url + "/queue/item/77/")),
                (a, b) -> true));
        final HttpResponse<String> started = mock(HttpResponse.class);
        when(started.statusCode()).thenReturn(200);
        when(started.body()).thenReturn("{\"executable\":{\"number\":7}}");
        final HttpResponse<String> ok = mock(HttpResponse.class);
        when(ok.statusCode()).thenReturn(200);
        final List<HttpRequest> sent = new ArrayList<>();
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(i -> {
            final HttpRequest request = i.getArgument(0, HttpRequest.class);
            sent.add(request);
            if (request.uri().getPath().endsWith("/api/json")) {
                return started;
            }
            return request.uri().getPath().endsWith("/buildWithParameters") ? created : ok;
        });
        return sent;
    }

    @Test
    void theTriggerGoesToTheRegisteredUrlWithItsCredential() throws Exception {
        when(targets.findAll()).thenReturn(List.of(target(1, FIRST, "env:JENKINS_FIRST_TOKEN", true)));
        final List<HttpRequest> sent = jenkinsRuns(FIRST);

        grader.dispatch(GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET);

        final HttpRequest trigger = sent.get(0);
        assertThat(trigger.uri().toString()).isEqualTo(FIRST + "/job/team/job/grade/buildWithParameters");
        assertThat(trigger.headers().firstValue("Authorization")).contains(basic("first-bot:first-token"));
        assertThat(observer.queryForObject("SELECT base_url FROM jenkins_dispatches WHERE job_id = ?",
                String.class, JOB_ID)).isEqualTo(FIRST);
    }

    @Test
    void changingTheDestinationDoesNotMoveAnAlreadyDispatchedJob() throws Exception {
        when(targets.findAll()).thenReturn(List.of(target(1, FIRST, "env:JENKINS_FIRST_TOKEN", true)));
        final List<HttpRequest> sent = jenkinsRuns(FIRST);
        grader.dispatch(GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET);
        sent.clear();

        when(targets.findAll()).thenReturn(List.of(target(1, FIRST, "env:JENKINS_FIRST_TOKEN", false),
                target(2, SECOND, "env:JENKINS_SECOND_TOKEN", true)));
        grader.cancel(JOB_ID, TARGET);

        assertThat(sent).hasSize(1);
        assertThat(sent.get(0).uri().toString()).isEqualTo(FIRST + "/job/team/job/grade/7/stop");
        assertThat(sent.get(0).headers().firstValue("Authorization")).contains(basic("first-bot:first-token"));
    }
}
