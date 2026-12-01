package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * How the dispatch and the cancel behave when GitHub, the network or the stored
 * data misbehave: what is retried, what is reported and what must never leak.
 */
@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class GitHubActionsGraderFailureModesTest {

    private static final String CREDENTIAL_REF = "env:GITHUB_ACTIONS_TOKEN";
    private static final String TOKEN = "ghs_SECRET-token-value";
    private static final String MALFORMED_TOKEN = "ghs_SECRET\nvalue";
    private static final String UPDATE_RUN_ID = "UPDATE github_dispatches SET workflow_run_id";

    private static final PipelineTarget TARGET = new PipelineTarget(
            1L, "GitHub Actions (default)", PipelineTargetKind.GITHUB_ACTIONS,
            "owner-test/repo-test", "grade.yml", "main", null,
            CREDENTIAL_REF, null, null, true, true, null, null, "test");

    @Mock
    private HttpClient httpClient;

    @Mock
    private HttpResponse<String> response;

    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private CredentialResolver credentials;

    private GitHubActionsGrader grader;

    @BeforeEach
    void setUp() {
        lenient().when(credentials.resolve(CREDENTIAL_REF)).thenReturn(TOKEN);
        grader = new GitHubActionsGrader(httpClient, credentials, jdbc);
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 503})
    void dispatch_tellsTheCallerHowLongToWait_whenGitHubSendsRetryAfter(final int status) throws Exception {
        claimsTheJob("8");
        answers(status, "", Map.of("retry-after", List.of("45")));

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(8L, UUID.randomUUID()), TARGET))
                .isInstanceOfSatisfying(TransientDispatchException.class, failure -> {
                    assertThat(failure.getRetryAfterSeconds()).isEqualTo(45L);
                    assertThat(failure).hasMessage(
                            "GitHub could not take the dispatch, may be transient: " + status + " (Retry-After: 45)");
                });
    }

    @Test
    void dispatch_doesNotInventAWait_whenRetryAfterIsNotANumberOfSeconds() throws Exception {
        claimsTheJob("9");
        answers(429, "", Map.of("retry-after", List.of("tomorrow")));

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(9L, UUID.randomUUID()), TARGET))
                .isInstanceOfSatisfying(TransientDispatchException.class, failure -> {
                    assertThat(failure.getRetryAfterSeconds()).isNull();
                    assertThat(failure).hasMessage("GitHub could not take the dispatch, may be transient: 429");
                });
    }

    @Test
    void dispatch_staysTransientAndKeepsTheInterruptFlag_whenTheThreadIsInterrupted() throws Exception {
        claimsTheJob("10");
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new InterruptedException("stop"));

        try {
            assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(10L, UUID.randomUUID()), TARGET))
                    .isInstanceOf(TransientDispatchException.class)
                    .hasMessageContaining("network error")
                    .hasCauseInstanceOf(InterruptedException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"workflow_run_id\": null}", "{\"workflow_run_id\": \"../..\"}", "<html>ok</html>"})
    void dispatch_acceptedWithAnUnusableRunId_recordsNoRunIdAndReturnsNone(final String body) throws Exception {
        claimsTheJob("11");
        answers(200, body, Map.of());

        final var receipt = grader.dispatch(GradingJob.pending(11L, UUID.randomUUID()), TARGET);

        assertThat(receipt.workflowRunId()).isNull();
        verify(jdbc, never()).update(startsWith(UPDATE_RUN_ID), any(Object[].class));
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 404, 500, 429})
    void dispatch_neverLogsOrReportsTheToken_whateverGitHubAnswers(final int status, final CapturedOutput output)
            throws Exception {
        claimsTheJob("12");
        answers(status, "{\"message\":\"Bad credentials\"}", Map.of());

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(12L, UUID.randomUUID()), TARGET))
                .satisfies(failure -> assertThat(failure.toString()).doesNotContain(TOKEN));
        assertThat(output.getAll()).doesNotContain(TOKEN);
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 422, 500})
    void cancel_doesNotThrowNorRetry_whenGitHubRefusesTheCancel(final int status, final CapturedOutput output)
            throws Exception {
        recordedRun("20", "555", "owner-test/repo-test");
        answers(status, "", Map.of());

        assertThatCode(() -> grader.cancel(20L, TARGET)).doesNotThrowAnyException();

        verify(httpClient).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        assertThat(output.getAll()).contains("Failed to cancel workflow run 555: HTTP " + status)
                .doesNotContain(TOKEN);
    }

    @Test
    void cancel_doesNothingButWarn_whenNoRunWasRecorded(final CapturedOutput output) throws Exception {
        when(jdbc.queryForList(contains("SELECT workflow_run_id"), eq(String.class), eq("21")))
                .thenReturn(List.of());

        assertThatCode(() -> grader.cancel(21L, TARGET)).doesNotThrowAnyException();

        verify(httpClient, never()).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        assertThat(output.getAll()).contains("Cannot cancel GradingJob 21: No workflow_run_id recorded");
    }

    @Test
    void cancel_sendsNothingAndLeaksNothing_whenTheCredentialIsNotAValidHeaderValue(final CapturedOutput output)
            throws Exception {
        recordedRun("22", "556", "owner-test/repo-test");
        when(credentials.resolve(CREDENTIAL_REF)).thenReturn(MALFORMED_TOKEN);

        assertThatCode(() -> grader.cancel(22L, TARGET)).doesNotThrowAnyException();

        verify(httpClient, never()).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        // The JDK quotes the whole header value in its exception: a token with a trailing newline
        // would otherwise reach the log through the stack trace.
        assertThat(output.getAll()).doesNotContain("ghs_SECRET");
    }

    @Test
    void dispatch_doesNotCarryTheTokenInTheFailure_whenTheCredentialIsNotAValidHeaderValue(
            final CapturedOutput output) {
        when(credentials.resolve(CREDENTIAL_REF)).thenReturn(MALFORMED_TOKEN);
        claimsTheJob("24");

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(24L, UUID.randomUUID()), TARGET))
                .isInstanceOf(PermanentDispatchException.class)
                .satisfies(failure -> {
                    for (Throwable link = failure; link != null; link = link.getCause()) {
                        assertThat(String.valueOf(link.getMessage())).doesNotContain("ghs_SECRET");
                    }
                });
        assertThat(output.getAll()).doesNotContain("ghs_SECRET");
    }

    @Test
    void cancel_sendsNothing_whenTheRecordedRepoDoesNotFormAUri() throws Exception {
        recordedRun("23", "557", "owner/re po");

        assertThatCode(() -> grader.cancel(23L, TARGET)).doesNotThrowAnyException();

        verify(httpClient, never()).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    private void claimsTheJob(final String jobId) {
        when(jdbc.update(any(String.class), eq(jobId))).thenReturn(1);
    }

    private void recordedRun(final String jobId, final String runId, final String repo) {
        when(jdbc.queryForList(contains("SELECT workflow_run_id"), eq(String.class), eq(jobId)))
                .thenReturn(List.of(runId));
        when(jdbc.queryForList(contains("SELECT repo"), eq(String.class), eq(jobId)))
                .thenReturn(List.of(repo));
    }

    private void answers(final int status, final String body, final Map<String, List<String>> headers)
            throws Exception {
        lenient().when(response.statusCode()).thenReturn(status);
        lenient().when(response.body()).thenReturn(body);
        lenient().when(response.headers()).thenReturn(HttpHeaders.of(headers, (k, v) -> true));
        when(httpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
    }
}
