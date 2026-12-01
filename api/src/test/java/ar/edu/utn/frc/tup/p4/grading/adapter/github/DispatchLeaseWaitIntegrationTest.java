package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.AbstractPostgresMigrationTest;
import ar.edu.utn.frc.tup.p4.grading.adapter.jenkins.JenkinsDispatchRepository;
import ar.edu.utn.frc.tup.p4.grading.adapter.jenkins.JenkinsGrader;
import ar.edu.utn.frc.tup.p4.grading.adapter.jenkins.JenkinsHttp;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.JenkinsEndpoint;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchInProgressException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingPipeline;
import ar.edu.utn.frc.tup.p4.grading.domain.port.JenkinsEndpointResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenIssuer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real dispatch adapters must report the remaining database lease, not a fresh five minutes. */
class DispatchLeaseWaitIntegrationTest extends AbstractPostgresMigrationTest {

    private static final String BASE = "https://jenkins.example";
    private static final PipelineTarget GITHUB = new PipelineTarget(
            1L, "github", PipelineTargetKind.GITHUB_ACTIONS, "org/tests", "grade.yml", "main", null,
            "env:GH_TOKEN", null, null, true, true, null, null, "test");
    private static final PipelineTarget JENKINS = new PipelineTarget(
            2L, "jenkins", PipelineTargetKind.JENKINS, "org/tests", "grade", "main", BASE,
            "env:JENKINS_TOKEN", null, null, true, false, null, null, "test");

    private static JdbcTemplate jdbc;

    @BeforeAll
    static void init() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM github_dispatches");
        jdbc.update("DELETE FROM jenkins_dispatches");
    }

    @ParameterizedTest
    @CsvSource({"true, 0, 290, 300", "false, 0, 290, 300",
        "true, 294, 1, 6", "false, 294, 1, 6"})
    void activeLeaseReportsOnlyItsRemainingTime(final boolean github, final int ageSeconds,
                                               final int minimumSeconds, final int maximumSeconds) {
        final GradingPipeline grader = github ? github() : jenkins();
        final String table = github ? "github_dispatches" : "jenkins_dispatches";
        if (github) {
            jdbc.update("INSERT INTO github_dispatches (job_id) VALUES ('7')");
        } else {
            jdbc.update("INSERT INTO jenkins_dispatches (job_id, base_url, jenkins_job) VALUES (7, ?, 'grade')", BASE);
        }
        jdbc.update("UPDATE " + table + " SET claimed_at = clock_timestamp() - (? * INTERVAL '1 second')",
                ageSeconds);

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(7L, UUID.randomUUID()),
                github ? GITHUB : JENKINS)).isInstanceOfSatisfying(DispatchInProgressException.class, failure ->
                        assertThat(failure.getWaitDuration()).isNotNull().isBetween(
                                Duration.ofSeconds(minimumSeconds), Duration.ofSeconds(maximumSeconds)));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class)).isEqualTo(1);
    }

    private static GitHubActionsGrader github() {
        final CredentialResolver credentials = mock(CredentialResolver.class);
        when(credentials.resolve("env:GH_TOKEN")).thenReturn("test-token");
        return new GitHubActionsGrader(mock(HttpClient.class), credentials, jdbc);
    }

    private static JenkinsGrader jenkins() {
        final JenkinsEndpointResolver resolver = mock(JenkinsEndpointResolver.class);
        when(resolver.resolveStored(BASE, "grade")).thenReturn(new JenkinsEndpoint(BASE, "grade", "bot", "token"));
        return new JenkinsGrader(mock(JenkinsHttp.class), resolver, new JenkinsDispatchRepository(jdbc),
                mock(JobTokenIssuer.class), new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())));
    }
}
