package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.AbstractPostgresTest;
import ar.edu.utn.frc.tup.p4.grading.domain.DispatchReceipt;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The GitHub claim and the run id commit in their own transaction, so a rollback
 * of the coordinator's transaction afterwards cannot undo them (issue #551).
 */
class GitHubActionsGraderDurabilityIntegrationTest extends AbstractPostgresTest {

    private static final long JOB_ID = 31L;
    private static final PipelineTarget TARGET = new PipelineTarget(
            1L, "gh", PipelineTargetKind.GITHUB_ACTIONS, "org/repo", "grade.yml", "main",
            null, "env:GH_TOKEN", null, null, true, false, null, null, "test");

    private static JdbcTemplate observer;
    private static DataSourceTransactionManager txManager;
    private static GitHubActionsGrader grader;
    private static HttpClient http;
    private static HttpResponse<String> response;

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

        final CredentialResolver credentials = mock(CredentialResolver.class);
        when(credentials.resolve("env:GH_TOKEN")).thenReturn("secret-token");

        http = mock(HttpClient.class);
        response = mock(HttpResponse.class);
        grader = new GitHubActionsGrader(http, credentials, appJdbc, txManager);
    }

    @BeforeEach
    void clean() {
        observer.update("DELETE FROM github_dispatches");
        reset(http);
    }

    private static int dispatchRows() {
        return observer.queryForObject("SELECT count(*) FROM github_dispatches WHERE job_id = ?",
                Integer.class, String.valueOf(JOB_ID));
    }

    @Test
    void anotherConnectionSeesTheClaimBeforeThePostReturns() throws Exception {
        final AtomicReference<Integer> seen = new AtomicReference<>();
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"workflow_run_id\": 999}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(i -> {
            if (seen.get() == null) {
                seen.set(dispatchRows());
            }
            return response;
        });

        grader.dispatch(GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET);

        assertThat(seen.get()).isEqualTo(1);
    }

    @Test
    void aRollbackOfTheCallersTransactionDoesNotUndoTheDispatch() throws Exception {
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"workflow_run_id\": 999}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);

        assertThatThrownBy(() -> new TransactionTemplate(txManager).executeWithoutResult(status -> {
            grader.dispatch(GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET);
            throw new IllegalStateException("coordinator write failed after 2xx");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(observer.queryForObject("SELECT workflow_run_id FROM github_dispatches WHERE job_id = ?",
                String.class, String.valueOf(JOB_ID))).isEqualTo("999");
    }

    @Test
    void aSubsequentDispatchDoesNotTriggerASecondPostWhenRowAlreadyExists() throws Exception {
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"workflow_run_id\": 999}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);

        // First attempt dispatches and commits in REQUIRES_NEW, then caller transaction rolls back
        assertThatThrownBy(() -> new TransactionTemplate(txManager).executeWithoutResult(status -> {
            grader.dispatch(GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET);
            throw new IllegalStateException("db write failed");
        })).isInstanceOf(IllegalStateException.class);

        // Next cycle attempts dispatch again
        final DispatchReceipt secondReceipt = grader.dispatch(
                GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET);

        assertThat(secondReceipt.workflowRunId()).isEqualTo("999");
        verify(http, times(1)).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }
}
