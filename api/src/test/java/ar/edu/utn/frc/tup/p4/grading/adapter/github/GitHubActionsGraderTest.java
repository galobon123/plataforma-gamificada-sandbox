package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import ar.edu.utn.frc.tup.p4.grading.adapter.AgentResultReader;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSelect;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;
import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchInProgressException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.ScoreResult;
import ar.edu.utn.frc.tup.p4.grading.domain.target.CredentialUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The grader talks to the repository, workflow, ref and credential of the
 * job's own destination (HU-10.2-T3), never to global configuration.
 */
@ExtendWith(MockitoExtension.class)
@ExtendWith(OutputCaptureExtension.class)
class GitHubActionsGraderTest {

    /** Credential reference held by the destination under test. */
    private static final String CREDENTIAL_REF = "env:GITHUB_ACTIONS_TOKEN";

    /** Base URL of a GitHub Enterprise Server, to prove the configured one is used. */
    private static final String GHES_API_BASE_URL = "https://ghe.example.edu/api/v3";

    /** Destination used by every case: its data is what the grader must use. */
    private static final PipelineTarget TARGET = new PipelineTarget(
            1L, "GitHub Actions (default)", PipelineTargetKind.GITHUB_ACTIONS,
            "owner-test/repo-test", "grade.yml", "main", null,
            CREDENTIAL_REF, null, null, true, true, null, null, "test");

    /** A registered Jenkins destination, wrong kind for this grader. */
    private static final PipelineTarget JENKINS_TARGET = new PipelineTarget(
            2L, "Jenkins Staging", PipelineTargetKind.JENKINS,
            "org/tests", "grading/Jenkinsfile", "main", "https://jenkins.example.edu",
            "env:JENKINS_API_TOKEN", null, null, true, false, null, null, "test");

    @Mock
    private HttpClient mockHttpClient;

    @Mock
    private HttpResponse<String> mockHttpResponse;

    @Mock
    private JdbcTemplate jdbcTemplate;

    @Mock
    private CredentialResolver credentials;

    private GitHubActionsGrader grader;

    @BeforeEach
    void setUp() {
        lenient().when(credentials.resolve(CREDENTIAL_REF)).thenReturn("fake-token");
        grader = new GitHubActionsGrader(mockHttpClient, credentials, jdbcTemplate);
    }

    @Test
    void dispatch_callsGitHubApi_withTargetDataAndToken() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("123"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn("{\"workflow_run_id\": 999}");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        var receipt = grader.dispatch(GradingJob.pending(123L, UUID.randomUUID()), TARGET);

        assertThat(receipt).isNotNull();
        assertThat(receipt.workflowRunId()).isEqualTo("999");

        verify(jdbcTemplate).update(
                "UPDATE github_dispatches SET workflow_run_id = ?, repo = ? WHERE job_id = ?",
                "999", "owner-test/repo-test", "123");

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(mockHttpClient).send(requestCaptor.capture(), any());
        HttpRequest request = requestCaptor.getValue();

        assertThat(request.uri().toString())
                .isEqualTo("https://api.github.com/repos/owner-test/repo-test/actions/workflows/grade.yml/dispatches");
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.headers().firstValue("Authorization")).contains("Bearer fake-token");
        assertThat(request.headers().firstValue("Accept")).contains("application/vnd.github+json");
        assertThat(request.headers().firstValue("X-GitHub-Api-Version")).contains("2026-03-10");

        String body = request.bodyPublisher().map(publisher -> {
            var stringBuilder = new StringBuilder();
            publisher.subscribe(new java.util.concurrent.Flow.Subscriber<java.nio.ByteBuffer>() {
                @Override public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
                    subscription.request(Long.MAX_VALUE);
                }
                @Override public void onNext(java.nio.ByteBuffer item) {
                    stringBuilder.append(java.nio.charset.StandardCharsets.UTF_8.decode(item).toString());
                }
                @Override public void onError(Throwable throwable) { }
                @Override public void onComplete() { }
            });
            return stringBuilder.toString();
        }).orElse("");

        assertThat(body).contains("\"ref\":\"main\"");
        assertThat(body).contains("\"job_id\":\"123\"");
        assertThat(body).contains("\"return_run_details\":true");
    }

    @Test
    void dispatch_logsAWarn_whenTheAcceptedDispatchHasNoRunId(final CapturedOutput output) throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("321"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(204);
        when(mockHttpResponse.body()).thenReturn("");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        var receipt = grader.dispatch(GradingJob.pending(321L, UUID.randomUUID()), TARGET);

        assertThat(receipt.workflowRunId()).isNull();
        assertThat(output.getOut() + output.getErr()).contains("no workflow_run_id");
        verify(jdbcTemplate).update(
                eq("INSERT INTO github_dispatches (job_id) VALUES (?) ON CONFLICT (job_id) DO NOTHING"),
                eq("321"));
    }

    @Test
    void dispatch_usesTheRepoWorkflowAndRefOfTheGivenDestination() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("77"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(201);
        when(mockHttpResponse.body()).thenReturn("");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        final PipelineTarget other = new PipelineTarget(
                9L, "Org mirror", PipelineTargetKind.GITHUB_ACTIONS,
                "other-org/other-repo", "ci/other.yml", "release", null,
                CREDENTIAL_REF, null, null, true, false, null, null, "test");

        grader.dispatch(GradingJob.pending(77L, UUID.randomUUID()), other);

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(mockHttpClient).send(requestCaptor.capture(), any());
        assertThat(requestCaptor.getValue().uri().toString())
                .isEqualTo("https://api.github.com/repos/other-org/other-repo/actions/workflows/ci/other.yml/dispatches");
        assertThat(readBody(requestCaptor.getValue())).contains("\"ref\":\"release\"");
    }

    @Test
    void dispatch_throwsTransientDispatchException_whenCredentialIsMissing() throws Exception {
        when(credentials.resolve(CREDENTIAL_REF))
                .thenThrow(new CredentialUnavailableException("Credential " + CREDENTIAL_REF + " is not configured"));

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(55L, UUID.randomUUID()), TARGET))
                .isInstanceOf(TransientDispatchException.class)
                .hasMessageContaining(CREDENTIAL_REF);

        verify(mockHttpClient, never()).send(any(), any());
    }

    @Test
    void dispatch_rejectsADestinationOfAnotherKind() throws Exception {
        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(6L, UUID.randomUUID()), JENKINS_TARGET))
                .isInstanceOf(PermanentDispatchException.class)
                .hasMessageContaining("not a GitHub Actions destination");

        verify(mockHttpClient, never()).send(any(), any());
        verify(credentials, never()).resolve(any());
    }

    @Test
    void dispatch_returnsExistingReceipt_whenAlreadyDispatched() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("2"))).thenReturn(0);
        when(jdbcTemplate.queryForList(any(String.class), eq(String.class), eq("2")))
                .thenReturn(List.of("1001"));

        var receipt = grader.dispatch(GradingJob.pending(2L, UUID.randomUUID()), TARGET);

        assertThat(receipt.workflowRunId()).isEqualTo("1001");
        verify(mockHttpClient, never()).send(any(), any());
    }

    @Test
    void dispatch_neverLogsTheToken(final CapturedOutput output) throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("5"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(201);
        when(mockHttpResponse.body()).thenReturn("");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        grader.dispatch(GradingJob.pending(5L, UUID.randomUUID()), TARGET);

        assertThat(output.getOut()).doesNotContain("fake-token");
        assertThat(output.getErr()).doesNotContain("fake-token");
    }

    @Test
    void cancel_callsCancelEndpoint_onTheDestinationOfTheJob() throws Exception {
        stubRecordedRun("12345", "888", "owner-test/repo-test");

        when(mockHttpResponse.statusCode()).thenReturn(202);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        grader.cancel(12345L, TARGET);

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(mockHttpClient).send(requestCaptor.capture(), any());
        HttpRequest request = requestCaptor.getValue();

        assertThat(request.uri().toString())
                .isEqualTo("https://api.github.com/repos/owner-test/repo-test/actions/runs/888/cancel");
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.headers().firstValue("Authorization")).contains("Bearer fake-token");
    }

    /** Issue #560: editing the repo of the target must not redirect the cancel of an in-flight job. */
    @Test
    void cancel_usesTheRepoRecordedAtDispatch_whenTheTargetRepoWasEditedAfterwards() throws Exception {
        stubRecordedRun("31", "888", "old-owner/old-repo");
        when(mockHttpResponse.statusCode()).thenReturn(202);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);
        final PipelineTarget edited = new PipelineTarget(
                1L, "GitHub Actions (default)", PipelineTargetKind.GITHUB_ACTIONS,
                "new-owner/new-repo", "grade.yml", "main", null,
                CREDENTIAL_REF, null, null, true, true, null, null, "test");

        grader.cancel(31L, edited);

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(mockHttpClient).send(requestCaptor.capture(), any());
        assertThat(requestCaptor.getValue().uri().toString())
                .isEqualTo("https://api.github.com/repos/old-owner/old-repo/actions/runs/888/cancel");
    }

    @Test
    void captureRun_cancelsTheRunRecordedAtCaptureEvenIfTheRecordChangesAfterwards() throws Exception {
        stubRecordedRun("41", "888", "old-owner/old-repo");
        final Runnable cancellation = grader.captureRun(41L, TARGET);
        lenient().when(jdbcTemplate.queryForList(contains("SELECT workflow_run_id"), eq(String.class), eq("41")))
                .thenReturn(List.of("999"));
        when(mockHttpResponse.statusCode()).thenReturn(202);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        cancellation.run();

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(mockHttpClient).send(requestCaptor.capture(), any());
        assertThat(requestCaptor.getValue().uri().toString())
                .isEqualTo("https://api.github.com/repos/old-owner/old-repo/actions/runs/888/cancel");
    }

    /** Rows dispatched before the repo was recorded keep working with the target's repo. */
    @Test
    void cancel_fallsBackToTheTargetRepo_whenTheDispatchRecordedNoRepo() throws Exception {
        stubRecordedRun("32", "777", null);
        when(mockHttpResponse.statusCode()).thenReturn(202);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        grader.cancel(32L, TARGET);

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(mockHttpClient).send(requestCaptor.capture(), any());
        assertThat(requestCaptor.getValue().uri().toString())
                .isEqualTo("https://api.github.com/repos/owner-test/repo-test/actions/runs/777/cancel");
    }

    @Test
    void dispatch_callsTheConfiguredApiBaseUrl() throws Exception {
        grader = new GitHubActionsGrader(mockHttpClient, credentials, jdbcTemplate,
                GHES_API_BASE_URL, false);

        when(jdbcTemplate.update(any(String.class), eq("321"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn("{\"workflow_run_id\": 999}");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        grader.dispatch(GradingJob.pending(321L, UUID.randomUUID()), TARGET);

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(mockHttpClient).send(requestCaptor.capture(), any());

        assertThat(requestCaptor.getValue().uri().toString())
                .isEqualTo("https://ghe.example.edu/api/v3/repos/owner-test/repo-test"
                        + "/actions/workflows/grade.yml/dispatches");
    }

    @Test
    void cancel_callsTheConfiguredApiBaseUrl() throws Exception {
        grader = new GitHubActionsGrader(mockHttpClient, credentials, jdbcTemplate,
                GHES_API_BASE_URL, false);

        when(jdbcTemplate.queryForList(contains("SELECT workflow_run_id"), eq(String.class), eq("54321")))
                .thenReturn(List.of("888"));
        when(jdbcTemplate.queryForList(contains("SELECT repo"), eq(String.class), eq("54321")))
                .thenReturn(List.of());
        when(mockHttpResponse.statusCode()).thenReturn(202);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        grader.cancel(54321L, TARGET);

        ArgumentCaptor<HttpRequest> requestCaptor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(mockHttpClient).send(requestCaptor.capture(), any());

        assertThat(requestCaptor.getValue().uri().toString())
                .isEqualTo("https://ghe.example.edu/api/v3/repos/owner-test/repo-test"
                        + "/actions/runs/888/cancel");
    }

    @Test
    void rejectsAnInsecureApiBaseUrl_withoutTheOptIn() {
        assertThatThrownBy(() -> new GitHubActionsGrader(mockHttpClient, credentials, jdbcTemplate,
                "http://ghe.example.edu/api/v3", false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void cancel_isBestEffort_whenCredentialIsMissing() throws Exception {
        stubRecordedRun("9", "888", "owner-test/repo-test");
        when(credentials.resolve(CREDENTIAL_REF))
                .thenThrow(new CredentialUnavailableException("Credential " + CREDENTIAL_REF + " is not configured"));

        org.junit.jupiter.api.Assertions.assertDoesNotThrow(() -> grader.cancel(9L, TARGET));

        verify(mockHttpClient, never()).send(any(), any());
    }

    @Test
    void dispatch_throwsPermanentDispatchException_whenTheCredentialIsNotAValidHeaderValue() {
        when(credentials.resolve(CREDENTIAL_REF)).thenReturn("bad\ntoken");
        when(jdbcTemplate.update(any(String.class), eq("66"))).thenReturn(1);

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(66L, UUID.randomUUID()), TARGET))
                .isInstanceOf(PermanentDispatchException.class)
                .hasMessageContaining("credential")
                .hasMessageNotContaining("URI");
    }

    @Test
    void dispatch_throwsTransientDispatchException_on5xx() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("500"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(500);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(500L, UUID.randomUUID()), TARGET))
                .isInstanceOf(TransientDispatchException.class)
                .hasMessage("GitHub could not take the dispatch, may be transient: 500");

        verify(jdbcTemplate, never()).update(startsWith("DELETE"), any(String.class));
    }

    @Test
    void dispatch_throwsPermanentDispatchException_on401() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("401"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(401);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(401L, UUID.randomUUID()), TARGET))
                .isInstanceOf(PermanentDispatchException.class)
                .hasMessageContaining("rejected the dispatch with 401");

        verify(jdbcTemplate, never()).update(startsWith("DELETE"), any(String.class));
    }

    @Test
    void dispatch_throwsTransientDispatchException_onIoException() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("999"))).thenReturn(1);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("Connection refused"));

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(999L, UUID.randomUUID()), TARGET))
                .isInstanceOf(TransientDispatchException.class)
                .hasMessageContaining("network error");

        verify(jdbcTemplate, never()).update(startsWith("DELETE"), any(String.class));
    }

    @Test
    void dispatch_throwsTransientDispatchException_on403WithZeroRemaining() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("403"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(403);
        java.net.http.HttpHeaders headers = java.net.http.HttpHeaders.of(
                java.util.Map.of("x-ratelimit-remaining", java.util.List.of("0")),
                (k, v) -> true
        );
        when(mockHttpResponse.headers()).thenReturn(headers);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(403L, UUID.randomUUID()), TARGET))
                .isInstanceOf(TransientDispatchException.class)
                .hasMessage("GitHub rate limit exceeded");

        verify(jdbcTemplate, never()).update(startsWith("DELETE"), any(String.class));
    }

    @Test
    void dispatch_throwsTransientDispatchException_on403WithRetryAfter() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("403"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(403);
        java.net.http.HttpHeaders headers = java.net.http.HttpHeaders.of(
                java.util.Map.of(
                        "retry-after", java.util.List.of("60"),
                        "x-ratelimit-remaining", java.util.List.of("42")),
                (k, v) -> true
        );
        when(mockHttpResponse.headers()).thenReturn(headers);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(403L, UUID.randomUUID()), TARGET))
                .isInstanceOfSatisfying(TransientDispatchException.class, failure -> {
                    assertThat(failure).hasMessage("GitHub rate limit exceeded (Retry-After: 60)");
                    assertThat(failure.getRetryAfterSeconds()).isEqualTo(60L);
                });

        verify(jdbcTemplate, never()).update(startsWith("DELETE"), any(String.class));
    }

    @Test
    void dispatch_throwsPermanentDispatchException_on403WithoutRateLimitSignals() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("403"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(403);
        when(mockHttpResponse.headers()).thenReturn(
                java.net.http.HttpHeaders.of(java.util.Map.of(), (k, v) -> true));
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(403L, UUID.randomUUID()), TARGET))
                .isInstanceOf(PermanentDispatchException.class)
                .hasMessageContaining("rejected the dispatch with 403");

        verify(jdbcTemplate, never()).update(startsWith("DELETE"), any(String.class));
    }

    @Test
    void dispatch_throwsPermanentDispatchException_on422() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("422"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(422);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(422L, UUID.randomUUID()), TARGET))
                .isInstanceOf(PermanentDispatchException.class)
                .hasMessageContaining("rejected the dispatch with 422");

        verify(jdbcTemplate, never()).update(startsWith("DELETE"), any(String.class));
    }

    @ParameterizedTest
    @ValueSource(ints = {402, 409, 410, 413, 415})
    void dispatch_throwsPermanentDispatchException_onClientErrorsThatRetryingCannotFix(final int status)
            throws Exception {
        when(jdbcTemplate.update(any(String.class), eq(String.valueOf(status)))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(status);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(status, UUID.randomUUID()), TARGET))
                .isInstanceOf(PermanentDispatchException.class)
                .hasMessageContaining("rejected the dispatch with " + status);
    }

    @ParameterizedTest
    @ValueSource(ints = {100, 301, 302, 307, 408, 429, 502, 503})
    void dispatch_throwsACountedTransientDispatchException_onTimeoutRateLimitAndServerErrors(final int status)
            throws Exception {
        when(jdbcTemplate.update(any(String.class), eq(String.valueOf(status)))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(status);
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(status, UUID.randomUUID()), TARGET))
                .isInstanceOf(TransientDispatchException.class)
                .isNotInstanceOf(DispatchInProgressException.class)
                .hasMessage("GitHub could not take the dispatch, may be transient: " + status);
    }

    @Test
    void dispatch_throwsTransientDispatchException_whenAlreadyDispatchedAndLeaseActive() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("3"))).thenReturn(0);
        when(jdbcTemplate.queryForList(any(String.class), eq(String.class), eq("3")))
                .thenReturn(Collections.singletonList(null));
        when(jdbcTemplate.update(contains("claimed_at = CURRENT_TIMESTAMP"), eq("3"))).thenReturn(0);

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(3L, UUID.randomUUID()), TARGET))
                .isInstanceOf(DispatchInProgressException.class)
                .hasMessageContaining("dispatch is currently in flight");

        verify(mockHttpClient, never()).send(any(), any());
    }

    @Test
    void dispatch_reclaimsLeaseAndDispatches_whenLeaseExpired() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("4"))).thenReturn(0);
        when(jdbcTemplate.queryForList(any(String.class), eq(String.class), eq("4")))
                .thenReturn(Collections.singletonList(null));
        when(jdbcTemplate.update(contains("claimed_at = CURRENT_TIMESTAMP"), eq("4"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn("{\"workflow_run_id\": 777}");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        var receipt = grader.dispatch(GradingJob.pending(4L, UUID.randomUUID()), TARGET);

        assertThat(receipt.workflowRunId()).isEqualTo("777");
        verify(jdbcTemplate).update(
                "UPDATE github_dispatches SET workflow_run_id = ?, repo = ? WHERE job_id = ?",
                "777", "owner-test/repo-test", "4");
    }

    @Test
    void cancel_doesNotThrow_onIoException() throws Exception {
        stubRecordedRun("111", "run-111", "owner-test/repo-test");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("Network error"));

        grader.cancel(111L, TARGET);
    }

    @Test
    void cancel_doesNotThrow_andInterruptsThread_onInterruptedException() throws Exception {
        stubRecordedRun("222", "run-222", "owner-test/repo-test");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new InterruptedException("Interrupted"));

        try {
            grader.cancel(222L, TARGET);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void dispatch_returnsExistingRunId_withoutCallingGitHub_whenAlreadyDispatched() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("123"))).thenReturn(0);
        when(jdbcTemplate.queryForList(any(String.class), eq(String.class), eq("123")))
                .thenReturn(List.of("already-run-999"));

        final var receipt = grader.dispatch(GradingJob.pending(123L, UUID.randomUUID()), TARGET);

        assertThat(receipt.workflowRunId()).isEqualTo("already-run-999");
        verify(mockHttpClient, never()).send(any(), any());
    }

    @Test
    void dispatch_executesClaimAndRunIdSaveInsideTransactions() throws Exception {
        final TransactionOperations mockTx = mock(TransactionOperations.class);
        when(mockTx.execute(any())).thenAnswer(inv -> inv.getArgument(0,
                org.springframework.transaction.support.TransactionCallback.class).doInTransaction(null));
        final GitHubActionsGrader transactionalGrader = new GitHubActionsGrader(
                mockHttpClient, credentials, jdbcTemplate, mockTx);

        when(jdbcTemplate.update(any(String.class), eq("555"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn("{\"workflow_run_id\": 777}");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        final var receipt = transactionalGrader.dispatch(GradingJob.pending(555L, UUID.randomUUID()), TARGET);

        assertThat(receipt.workflowRunId()).isEqualTo("777");
        verify(mockTx).execute(any());
        verify(mockTx).executeWithoutResult(any());
    }

    @Test
    void dispatch_reclaimsExpiredLease_andDispatchesWhenLeaseExpired() throws Exception {
        when(jdbcTemplate.update(startsWith("INSERT INTO github_dispatches"), eq("666"))).thenReturn(0);
        when(jdbcTemplate.queryForList(any(String.class), eq(String.class), eq("666")))
                .thenReturn(List.of());
        when(jdbcTemplate.update(startsWith("UPDATE github_dispatches SET claimed_at"), eq("666"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn("{\"workflow_run_id\": 888}");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        final var receipt = grader.dispatch(GradingJob.pending(666L, UUID.randomUUID()), TARGET);

        assertThat(receipt.workflowRunId()).isEqualTo("888");
        verify(mockHttpClient).send(any(), any());
    }

    @Test
    void dispatch_throwsDispatchInProgressException_whenLeaseStillActiveAndNoRunId() throws Exception {
        when(jdbcTemplate.update(startsWith("INSERT INTO github_dispatches"), eq("777"))).thenReturn(0);
        when(jdbcTemplate.queryForList(any(String.class), eq(String.class), eq("777")))
                .thenReturn(List.of());
        when(jdbcTemplate.update(startsWith("UPDATE github_dispatches SET claimed_at"), eq("777"))).thenReturn(0);

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(777L, UUID.randomUUID()), TARGET))
                .isInstanceOf(DispatchInProgressException.class)
                .hasMessageContaining("in flight");
        verify(mockHttpClient, never()).send(any(), any());
    }

    @Test
    void kind_isGithubActions() {
        assertThat(grader.kind()).isEqualTo(PipelineTargetKind.GITHUB_ACTIONS);
    }

    @Test
    void simulacro_gitHubActionsGraderPath_scoresDecimalPointsCorrectly() throws Exception {
        when(jdbcTemplate.update(any(String.class), eq("123"))).thenReturn(1);
        when(mockHttpResponse.statusCode()).thenReturn(200);
        when(mockHttpResponse.body()).thenReturn("{\"workflow_run_id\": 999}");
        when(mockHttpClient.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(mockHttpResponse);

        final var receipt = grader.dispatch(GradingJob.pending(123L, UUID.randomUUID()), TARGET);
        assertThat(receipt).isNotNull();
        assertThat(receipt.workflowRunId()).isEqualTo("999");

        // Decimal points configuration simulation on the GitHub Actions execution path
        final GradingConfig decimalConfig = new GradingConfig(1, "java21-junit", "runner:v1", null, List.of(
                new GradingSuite("s1", "Suite 1", BigDecimal.valueOf(33.33), new GradingSelect(List.of("A")), ScoringMode.PROPORTIONAL),
                new GradingSuite("s2", "Suite 2", BigDecimal.valueOf(33.33), new GradingSelect(List.of("B")), ScoringMode.PROPORTIONAL),
                new GradingSuite("s3", "Suite 3", BigDecimal.valueOf(33.34), new GradingSelect(List.of("C")), ScoringMode.PROPORTIONAL)
        ));

        final String resultJson = """
                {
                  "status": "COMPLETED",
                  "compilation": {"status": "OK"},
                  "suites": [
                    {"id": "s1", "status": "COMPLETED", "discovered": [{"class_name": "A", "method_name": "t1"}, {"class_name": "A", "method_name": "t2"}]},
                    {"id": "s2", "status": "COMPLETED", "discovered": [{"class_name": "B", "method_name": "t1"}]},
                    {"id": "s3", "status": "COMPLETED", "discovered": [{"class_name": "C", "method_name": "t1"}]}
                  ],
                  "tests": [
                    {"suite": "s1", "class_name": "A", "method_name": "t1", "status": "PASSED"},
                    {"suite": "s1", "class_name": "A", "method_name": "t2", "status": "FAILED"},
                    {"suite": "s2", "class_name": "B", "method_name": "t1", "status": "PASSED"},
                    {"suite": "s3", "class_name": "C", "method_name": "t1", "status": "PASSED"}
                  ]
                }
                """;

        final ScoreResult score = AgentResultReader.score(decimalConfig, resultJson);

        // s1: 33.33 * 1 / 2 = 16.67
        // s2: 33.33
        // s3: 33.34
        // total earned: 16.67 + 33.33 + 33.34 = 83.34
        assertThat(score.suites().get(0).earned()).isEqualByComparingTo(new BigDecimal("16.67"));
        assertThat(score.suites().get(1).earned()).isEqualByComparingTo(new BigDecimal("33.33"));
        assertThat(score.suites().get(2).earned()).isEqualByComparingTo(new BigDecimal("33.34"));
        assertThat(score.earned()).isEqualByComparingTo(new BigDecimal("83.34"));
        assertThat(score.max()).isEqualByComparingTo(new BigDecimal("100.00"));
    }

    /**
     * Stubs what {@code github_dispatches} holds for a job.
     *
     * @param jobId job id as the grader writes it
     * @param runId recorded workflow run id
     * @param repo repository recorded at dispatch, {@code null} for rows that predate the column
     */
    private void stubRecordedRun(final String jobId, final String runId, final String repo) {
        when(jdbcTemplate.queryForList(contains("SELECT workflow_run_id"), eq(String.class), eq(jobId)))
                .thenReturn(List.of(runId));
        when(jdbcTemplate.queryForList(contains("SELECT repo"), eq(String.class), eq(jobId)))
                .thenReturn(repo == null ? Collections.emptyList() : List.of(repo));
    }

    private static String readBody(final HttpRequest request) {
        return request.bodyPublisher().map(publisher -> {
            var stringBuilder = new StringBuilder();
            publisher.subscribe(new java.util.concurrent.Flow.Subscriber<java.nio.ByteBuffer>() {
                @Override public void onSubscribe(java.util.concurrent.Flow.Subscription subscription) {
                    subscription.request(Long.MAX_VALUE);
                }
                @Override public void onNext(java.nio.ByteBuffer item) {
                    stringBuilder.append(java.nio.charset.StandardCharsets.UTF_8.decode(item).toString());
                }
                @Override public void onError(Throwable throwable) { }
                @Override public void onComplete() { }
            });
            return stringBuilder.toString();
        }).orElse("");
    }
}
