package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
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
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The claim and the token are committed before Jenkins gets the POST, and a
 * failure of the caller's transaction afterwards cannot undo them.
 */
class JenkinsGraderDurabilityIntegrationTest extends AbstractPostgresTest {

    private static final long JOB_ID = 31L;
    /** Destination argument of the target-based port; the dispatch resolves its endpoint from it. */
    private static final PipelineTarget TARGET = new PipelineTarget(
            1L, "jenkins", PipelineTargetKind.JENKINS, "org/tests", "team/grade", "main",
            "https://jenkins.example.edu", "env:JENKINS_API_TOKEN", null, null, true, false, null, null, "test");
    private static final String BASE = "https://jenkins.example";

    private static JdbcTemplate observer;
    private static DataSourceTransactionManager txManager;
    private static JenkinsGrader grader;
    private static HttpClient http;
    private static HttpResponse<String> response;
    private static HttpResponse<String> started;

    private static DriverManagerDataSource dataSource() {
        return new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    @BeforeAll
    static void wire() {
        Flyway.configure().dataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())
                .load().migrate();
        final DriverManagerDataSource appSource = dataSource();
        final JdbcTemplate appJdbc = new JdbcTemplate(appSource);
        txManager = new DataSourceTransactionManager(appSource);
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
        response = mock(HttpResponse.class);
        started = mock(HttpResponse.class);
        final JenkinsProperties props = new JenkinsProperties(BASE, "grade", "bot", "api-token", false);
        grader = new JenkinsGrader(new JenkinsHttp(http, new JenkinsTimeouts(Duration.ofSeconds(5),
                Duration.ofSeconds(10), Duration.ofSeconds(3), Duration.ofMillis(500), Duration.ofMinutes(3)),
                Clock::systemUTC), new PropertiesJenkinsEndpointResolver(props), new JenkinsDispatchRepository(appJdbc), issuer, requiresNew);
    }

    @BeforeEach
    void clean() {
        observer.update("DELETE FROM jenkins_dispatches");
        observer.update("DELETE FROM agent_job_token");
    }

    private static void jenkinsAnswers(final int status, final String location) throws Exception {
        when(response.statusCode()).thenReturn(status);
        when(response.headers()).thenReturn(HttpHeaders.of(
                location == null ? Map.of() : Map.of("Location", List.of(location)), (a, b) -> true));
        when(started.statusCode()).thenReturn(200);
        when(started.body()).thenReturn("{\"executable\":{\"number\":7}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(i -> answer(i));
    }

    // The trigger gets the given answer and the queue item read a started build.
    private static HttpResponse<String> answer(final InvocationOnMock call) {
        return call.getArgument(0, HttpRequest.class).uri().getPath().endsWith("/api/json") ? started : response;
    }

    private static int dispatchRows() {
        return observer.queryForObject("SELECT count(*) FROM jenkins_dispatches WHERE job_id = ?",
                Integer.class, JOB_ID);
    }

    private static int liveTokens() {
        return observer.queryForObject("SELECT count(*) FROM agent_job_token WHERE job_id = ?"
                + " AND revoked_at IS NULL", Integer.class, JOB_ID);
    }

    @Test
    void anotherConnectionSeesTheClaimAndTheTokenBeforeThePostReturns() throws Exception {
        final AtomicReference<List<Integer>> seen = new AtomicReference<>();
        jenkinsAnswers(201, BASE + "/queue/item/77/");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(i -> {
            if (seen.get() == null) {
                seen.set(List.of(dispatchRows(), liveTokens()));
            }
            return answer(i);
        });

        grader.dispatch(GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET);

        assertThat(seen.get()).containsExactly(1, 1);
    }

    @Test
    void aRollbackOfTheCallersTransactionDoesNotUndoTheDispatch() throws Exception {
        jenkinsAnswers(201, BASE + "/queue/item/77/");

        assertThatThrownBy(() -> new TransactionTemplate(txManager).executeWithoutResult(status -> {
            grader.dispatch(GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET);
            throw new IllegalStateException("the coordinator failed after the 201");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(observer.queryForObject("SELECT queue_item_id FROM jenkins_dispatches WHERE job_id = ?",
                Long.class, JOB_ID)).isEqualTo(77L);
        assertThat(liveTokens()).isEqualTo(1);
    }

    @Test
    void aRefusedRequestReleasesTheRowAndRevokesTheTokenEvenInsideACallerTransaction() throws Exception {
        jenkinsAnswers(503, null);

        assertThatThrownBy(() -> new TransactionTemplate(txManager).executeWithoutResult(status ->
                grader.dispatch(GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET)))
                .isInstanceOf(TransientDispatchException.class);

        assertThat(dispatchRows()).isZero();
        assertThat(liveTokens()).isZero();
    }
}
