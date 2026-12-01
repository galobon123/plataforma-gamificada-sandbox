package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.adapter.AgentResultReader;
import ar.edu.utn.frc.tup.p4.grading.adapter.jenkins.JenkinsDispatchRepository.Dispatch;
import ar.edu.utn.frc.tup.p4.grading.domain.DispatchReceipt;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfig;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSelect;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.config.ScoringMode;
import ar.edu.utn.frc.tup.p4.grading.domain.scoring.ScoreResult;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchInProgressException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.IssuedJobToken;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenIssuer;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JenkinsGraderTest {

    private static final String BASE = "https://jenkins.example/ci";
    private static final String API_TOKEN = "api-token-secret";
    private static final String JOB_TOKEN = "eyJ.job-token.secret";
    private static final long JOB_ID = 123L;
    /** Destination argument of the target-based port; the dispatch resolves its endpoint from it. */
    private static final PipelineTarget TARGET = new PipelineTarget(
            1L, "jenkins", PipelineTargetKind.JENKINS, "org/tests", "team/grade", "main",
            "https://jenkins.example.edu", "env:JENKINS_API_TOKEN", null, null, true, false, null, null, "test");

    @Mock
    private HttpClient http;
    @Mock
    private HttpResponse<String> response;
    @Mock
    private HttpResponse<String> started;
    @Mock
    private JenkinsDispatchRepository repository;
    @Mock
    private JobTokenIssuer issuer;

    private JenkinsGrader grader;
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        grader = grader("folder/grade");
        lenient().when(issuer.issue(JOB_ID))
                .thenReturn(new IssuedJobToken(JOB_TOKEN, "jti", Instant.parse("2030-01-01T00:00:00Z")));
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(JenkinsGrader.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(JenkinsGrader.class)).detachAppender(logs);
    }

    private JenkinsGrader grader(final String jobName) {
        final JenkinsProperties props = new JenkinsProperties(BASE, jobName, "bot", API_TOKEN, false);
        return new JenkinsGrader(new JenkinsHttp(http, new JenkinsTimeouts(Duration.ofSeconds(5),
                Duration.ofSeconds(10), Duration.ofSeconds(3), Duration.ofMillis(500), Duration.ofMinutes(3)),
                Clock::systemUTC), new PropertiesJenkinsEndpointResolver(props), repository, issuer, transactions);
    }

    /** Records where each transaction begins and ends. */
    private final List<String> events = new ArrayList<>();
    private final TransactionOperations transactions = new TransactionOperations() {
        @Override
        public <T> T execute(final TransactionCallback<T> action) {
            events.add("begin");
            try {
                return action.doInTransaction(null);
            } finally {
                events.add("end");
            }
        }
    };

    private void record(final String event) {
        events.add(event);
    }

    private static GradingJob job() {
        return GradingJob.pending(JOB_ID, UUID.randomUUID());
    }

    private void respond(final int status, final String location) throws Exception {
        when(response.statusCode()).thenReturn(status);
        lenient().when(response.headers()).thenReturn(HttpHeaders.of(
                location == null ? Map.of() : Map.of("Location", List.of(location)), (a, b) -> true));
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(this::answer);
    }

    // Jenkins answers the trigger with the stubbed response and the queue item read with build 9.
    private HttpResponse<String> answer(final InvocationOnMock call) {
        if (!call.getArgument(0, HttpRequest.class).uri().getPath().endsWith("/api/json")) {
            return response;
        }
        when(started.statusCode()).thenReturn(200);
        when(started.body()).thenReturn("{\"executable\":{\"number\":9}}");
        return started;
    }

    // The first request sent, the trigger when there is one.
    private HttpRequest sent() throws Exception {
        final ArgumentCaptor<HttpRequest> captor = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, atLeastOnce()).send(captor.capture(), any(HttpResponse.BodyHandler.class));
        return captor.getAllValues().get(0);
    }

    private static String body(final HttpRequest request) {
        final List<ByteBuffer> chunks = new ArrayList<>();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(final Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(final ByteBuffer item) {
                chunks.add(item);
            }

            @Override
            public void onError(final Throwable throwable) {
                throw new IllegalStateException(throwable);
            }

            @Override
            public void onComplete() {
                // nothing to release
            }
        });
        final StringBuilder out = new StringBuilder();
        chunks.forEach(c -> out.append(StandardCharsets.UTF_8.decode(c)));
        return out.toString();
    }

    private void freshClaim() {
        when(repository.insertIfAbsent(JOB_ID, TARGET.baseUrl(), TARGET.workflow())).thenReturn(true);
        lenient().when(repository.saveQueueItem(JOB_ID, 77L)).thenReturn(true);
    }

    private String allLogs() {
        final StringBuilder out = new StringBuilder();
        logs.list.forEach(e -> out.append(e.getFormattedMessage()).append(e.getThrowableProxy() == null ? ""
                : e.getThrowableProxy().getMessage()));
        return out.toString();
    }

    @Test
    void kindIsJenkins() {
        assertThat(grader.kind()).isEqualTo(PipelineTargetKind.JENKINS);
    }

    @Test
    void dispatchPostsTheFormToBuildWithParametersWithBasicAuth() throws Exception {
        freshClaim();
        respond(201, BASE + "/queue/item/77/");

        final DispatchReceipt receipt = grader.dispatch(job(), TARGET);

        assertThat(receipt.workflowRunId()).isEqualTo("jenkins:team/grade#9");
        verify(repository).saveQueueItem(JOB_ID, 77L);
        final HttpRequest request = sent();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.uri().toString())
                .isEqualTo(TARGET.baseUrl() + JenkinsResponses.jobPath(TARGET.workflow()) + "/buildWithParameters");
        assertThat(request.headers().firstValue("Authorization")).contains("Basic "
                + Base64.getEncoder().encodeToString(("bot:" + API_TOKEN).getBytes(StandardCharsets.UTF_8)));
        assertThat(request.headers().firstValue("Content-Type")).contains("application/x-www-form-urlencoded");
        assertThat(body(request)).isEqualTo("GRADER_JOB_ID=123&GRADER_JOB_TOKEN=" + JOB_TOKEN);
        assertThat(request.timeout()).contains(Duration.ofSeconds(10));
    }

    @Test
    void theJobTokenNeverGoesInTheUrl() throws Exception {
        freshClaim();
        respond(201, BASE + "/queue/item/77/");

        grader.dispatch(job(), TARGET);

        assertThat(sent().uri().toString()).doesNotContain(JOB_TOKEN).doesNotContain(API_TOKEN);
    }

    @Test
    void aJobWithoutARunBudgetKeepsTheDefaultTokenLifetimeOnItsFirstClaim() throws Exception {
        freshClaim();
        respond(201, BASE + "/queue/item/77/");

        grader.dispatch(job(), TARGET);

        verify(issuer).issue(JOB_ID);
        verify(issuer, never()).issueForRun(anyLong(), any(Duration.class));
    }

    @Test
    void aCompositionJobGetsATokenSizedByItsRunBudgetOnItsFirstClaim() throws Exception {
        freshClaim();
        respond(201, BASE + "/queue/item/77/");
        when(issuer.issueForRun(JOB_ID, Duration.ofSeconds(1230)))
                .thenReturn(new IssuedJobToken(JOB_TOKEN, "jti", Instant.parse("2030-01-01T00:00:00Z")));

        grader.dispatch(job(), TARGET, 1230);

        verify(issuer).issueForRun(JOB_ID, Duration.ofSeconds(1230));
        verify(issuer, never()).issue(JOB_ID);
        assertThat(body(sent())).isEqualTo("GRADER_JOB_ID=123&GRADER_JOB_TOKEN=" + JOB_TOKEN);
    }

    @Test
    void aReclaimedJobWithoutARunBudgetKeepsTheDefaultTokenLifetime() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch("https://old.example", "old", null, null)));
        when(repository.reclaimExpired(JOB_ID)).thenReturn(true);
        respond(201, "https://old.example/queue/item/5/");

        grader.dispatch(job(), TARGET);

        verify(issuer).issue(JOB_ID);
        verify(issuer, never()).issueForRun(anyLong(), any(Duration.class));
    }

    @Test
    void aReclaimedCompositionJobGetsATokenSizedByItsRunBudget() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch("https://old.example", "old", null, null)));
        when(repository.reclaimExpired(JOB_ID)).thenReturn(true);
        respond(201, "https://old.example/queue/item/5/");
        when(issuer.issueForRun(JOB_ID, Duration.ofSeconds(1230)))
                .thenReturn(new IssuedJobToken(JOB_TOKEN, "jti", Instant.parse("2030-01-01T00:00:00Z")));

        grader.dispatch(job(), TARGET, 1230);

        verify(issuer).issueForRun(JOB_ID, Duration.ofSeconds(1230));
        verify(issuer, never()).issue(JOB_ID);
    }

    @Test
    void anAlreadyDispatchedJobIsNotTriggeredAgainButItsQueueItemIsRead() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch(BASE, "folder/grade", 77L, null)));
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(this::answer);

        assertThat(grader.dispatch(job(), TARGET).workflowRunId()).isEqualTo("jenkins:folder/grade#9");

        final HttpRequest request = sent();
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.uri().toString()).isEqualTo(BASE + "/queue/item/77/api/json");
        assertThat(request.headers().firstValue("Authorization")).isPresent();
        verify(issuer, never()).issue(JOB_ID);
    }

    @Test
    void aLiveLeaseIsTransient() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch(BASE, "folder/grade", null, null)));
        when(repository.reclaimExpired(JOB_ID)).thenReturn(false);

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(DispatchInProgressException.class);
        verify(http, never()).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void anExpiredLeaseIsReclaimedAndDispatchedToTheTargetFixedTheFirstTime() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch("https://old.example", "old", null, null)));
        when(repository.reclaimExpired(JOB_ID)).thenReturn(true);
        respond(201, "https://old.example/queue/item/5/");

        grader.dispatch(job(), TARGET);

        assertThat(sent().uri().toString()).isEqualTo("https://old.example/job/old/buildWithParameters");
        verify(repository).saveQueueItem(JOB_ID, 5L);
    }

    @Test
    void aMissingRowAfterAConflictIsTransient() {
        when(repository.insertIfAbsent(JOB_ID, TARGET.baseUrl(), TARGET.workflow())).thenReturn(false);
        when(repository.find(JOB_ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(DispatchInProgressException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 503, 429})
    void serverErrorsAndRateLimitAreTransient(final int status) throws Exception {
        freshClaim();
        respond(status, null);

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET))
                .isInstanceOf(TransientDispatchException.class)
                .isNotInstanceOf(DispatchInProgressException.class)
                .hasMessageContaining(String.valueOf(status))
                .hasMessageNotContaining(JOB_TOKEN).hasMessageNotContaining(API_TOKEN);
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 403, 404})
    void clientErrorsArePermanent(final int status) throws Exception {
        freshClaim();
        respond(status, null);

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET))
                .isInstanceOf(PermanentDispatchException.class)
                .hasMessageContaining(String.valueOf(status))
                .hasMessageNotContaining(JOB_TOKEN).hasMessageNotContaining(API_TOKEN);
    }

    @Test
    void anUnexpectedStatusIsPermanent() throws Exception {
        freshClaim();
        respond(200, null);

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(PermanentDispatchException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "https://jenkins.example/queue/", "https://jenkins.example/queue/item/x/",
        "https://jenkins.example/job/grade/5/", "not a uri"})
    void aCreatedWithoutAValidLocationIsPermanent(final String location) throws Exception {
        freshClaim();
        respond(201, location.isEmpty() ? null : location);

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(PermanentDispatchException.class)
                .hasMessageNotContaining(JOB_TOKEN);
        verify(repository, never()).saveQueueItem(any(Long.class), any(Long.class));
    }

    @Test
    void anIoErrorIsTransientAndDoesNotLeakTheTokens() throws Exception {
        freshClaim();
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("connection reset"));

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(TransientDispatchException.class)
                .hasMessageNotContaining(JOB_TOKEN).hasMessageNotContaining(API_TOKEN);
    }

    @Test
    void aTimeoutIsTransient() throws Exception {
        freshClaim();
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new HttpTimeoutException("timed out"));

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(TransientDispatchException.class);
    }

    @Test
    void anInterruptionIsTransientAndKeepsTheFlag() throws Exception {
        freshClaim();
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new InterruptedException("stop"));
        try {
            assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(TransientDispatchException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void noTokenAppearsInAnyLogLine() throws Exception {
        freshClaim();
        respond(201, BASE + "/queue/item/77/");
        grader.dispatch(job(), TARGET);

        lenient().when(repository.insertIfAbsent(JOB_ID, TARGET.baseUrl(), TARGET.workflow())).thenReturn(true);
        when(response.statusCode()).thenReturn(503);
        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(TransientDispatchException.class);

        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch(BASE, "folder/grade", 77L, null)));
        grader.cancel(JOB_ID, TARGET);

        assertThat(logs.list).isNotEmpty();
        assertThat(allLogs()).doesNotContain(JOB_TOKEN).doesNotContain(API_TOKEN)
                .doesNotContain("Basic ").doesNotContain("Authorization");
    }

    @Test
    void cancelStopsTheBuildWhenTheNumberIsKnown() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch(BASE, "folder/grade", 77L, 9)));
        respond(200, null);

        grader.cancel(JOB_ID, TARGET);

        final HttpRequest request = sent();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.uri().toString()).isEqualTo(BASE + "/job/folder/job/grade/9/stop");
        assertThat(request.headers().firstValue("Authorization")).isPresent();
        verify(issuer).revoke(JOB_ID);
    }

    @Test
    void cancelRemovesTheQueueItemWhenThereIsNoBuildYet() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch(BASE, "folder/grade", 77L, null)));
        respond(204, null);

        grader.cancel(JOB_ID, TARGET);

        final HttpRequest request = sent();
        assertThat(request.method()).isEqualTo("POST");
        assertThat(request.uri().toString()).isEqualTo(BASE + "/queue/cancelItem?id=77");
        verify(issuer).revoke(JOB_ID);
    }

    @Test
    void captureRunCancelsOnlyTheRunAndTokensCapturedBeforeAFastRedispatch() throws Exception {
        final UUID oldToken = UUID.randomUUID();
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch(BASE, "folder/grade", 77L, 9)));
        when(issuer.activeTokenIds(JOB_ID)).thenReturn(List.of(oldToken));
        final Runnable cancellation = grader.captureRun(JOB_ID, TARGET);
        // A fast redispatch of the same job: another build is recorded and another token is issued.
        lenient().when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch(BASE, "folder/grade", 88L, 10)));
        respond(200, null);

        cancellation.run();

        assertThat(sent().uri().toString()).isEqualTo(BASE + "/job/folder/job/grade/9/stop");
        verify(issuer).revoke(List.of(oldToken));
        verify(issuer, never()).revoke(JOB_ID);
    }

    @Test
    void captureRunStillRevokesTheCapturedTokensWhenTheStopFails() throws Exception {
        final UUID oldToken = UUID.randomUUID();
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch(BASE, "folder/grade", 77L, 9)));
        when(issuer.activeTokenIds(JOB_ID)).thenReturn(List.of(oldToken));
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("down"));

        assertThatCode(() -> grader.captureRun(JOB_ID, TARGET).run()).doesNotThrowAnyException();

        verify(issuer).revoke(List.of(oldToken));
    }

    @Test
    void cancelUsesTheUrlStoredAtDispatchNotTheCurrentOne() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch("https://old.example", "old", null, 3)));
        respond(200, null);

        grader.cancel(JOB_ID, TARGET);

        assertThat(sent().uri().toString()).isEqualTo("https://old.example/job/old/3/stop");
    }

    @Test
    void cancelWithoutRecordWarnsRevokesAndDoesNotThrow() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.empty());

        assertThatCode(() -> grader.cancel(JOB_ID, TARGET)).doesNotThrowAnyException();

        verify(http, never()).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        verify(issuer).revoke(JOB_ID);
        assertThat(logs.list).anyMatch(e -> e.getLevel().toString().equals("WARN"));
    }

    @Test
    void cancelWithRecordButNoIdentifiersOnlyRevokes() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch(BASE, "folder/grade", null, null)));

        grader.cancel(JOB_ID, TARGET);

        verify(http, never()).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
        verify(issuer).revoke(JOB_ID);
    }

    @Test
    void cancelNeverThrowsWhateverFails() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch(BASE, "folder/grade", 77L, null)));
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("down"));
        doThrow(new IllegalStateException("db down")).when(issuer).revoke(JOB_ID);

        assertThatCode(() -> grader.cancel(JOB_ID, TARGET)).doesNotThrowAnyException();
        verify(issuer).revoke(JOB_ID);
    }

    @Test
    void cancelSurvivesARepositoryFailureAndStillRevokes() {
        when(repository.find(JOB_ID)).thenThrow(new IllegalStateException("db down"));

        assertThatCode(() -> grader.cancel(JOB_ID, TARGET)).doesNotThrowAnyException();
        verify(issuer).revoke(JOB_ID);
    }

    @Test
    void cancelWithAnErrorStatusIsOnlyLogged() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch(BASE, "folder/grade", 77L, 2)));
        respond(404, null);

        assertThatCode(() -> grader.cancel(JOB_ID, TARGET)).doesNotThrowAnyException();
        assertThat(allLogs()).contains("404");
    }

    @Test
    void theClaimAndTheTokenCommitBeforeThePostAndTheQueueItemIsSavedAfterIt() throws Exception {
        when(repository.insertIfAbsent(JOB_ID, TARGET.baseUrl(), TARGET.workflow())).thenAnswer(i -> {
            record("claim");
            return true;
        });
        when(issuer.issue(JOB_ID)).thenAnswer(i -> {
            record("issue");
            return new IssuedJobToken(JOB_TOKEN, "jti", Instant.parse("2030-01-01T00:00:00Z"));
        });
        when(repository.saveQueueItem(JOB_ID, 77L)).thenAnswer(i -> {
            record("save");
            return true;
        });
        when(response.statusCode()).thenReturn(201);
        when(response.headers()).thenReturn(HttpHeaders.of(
                Map.of("Location", List.of(BASE + "/queue/item/77/")), (a, b) -> true));
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(i -> {
            record("http");
            return answer(i);
        });

        grader.dispatch(job(), TARGET);

        assertThat(events).containsExactly("begin", "claim", "issue", "end", "http", "begin", "save", "end",
                "http", "begin", "end");
    }

    @ParameterizedTest
    @ValueSource(ints = {429, 503})
    void whenJenkinsDoesNotAcceptTheRequestTheRowIsReleasedAndTheTokenRevoked(final int status) throws Exception {
        freshClaim();
        respond(status, null);
        doAnswer(i -> events.add("release")).when(repository).release(JOB_ID);
        doAnswer(i -> events.add("revoke")).when(issuer).revoke(JOB_ID);

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(TransientDispatchException.class);

        assertThat(events).containsExactly("begin", "end", "begin", "release", "revoke", "end");
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 401, 404})
    void aPermanentRejectionReleasesTheRowAndRevokesTheToken(final int status) throws Exception {
        freshClaim();
        respond(status, null);

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(PermanentDispatchException.class);

        verify(repository).release(JOB_ID);
        verify(issuer).revoke(JOB_ID);
    }

    @ParameterizedTest
    @ValueSource(ints = {500, 502, 504})
    void otherServerErrorsStayUnderTheLeaseBecauseTheBuildMayBeQueued(final int status) throws Exception {
        freshClaim();
        respond(status, null);

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(TransientDispatchException.class);

        verify(repository, never()).release(JOB_ID);
        verify(issuer, never()).revoke(JOB_ID);
    }

    @Test
    void aNetworkFailureStaysUnderTheLease() throws Exception {
        freshClaim();
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("reset"));

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(TransientDispatchException.class);

        verify(repository, never()).release(JOB_ID);
        verify(issuer, never()).revoke(JOB_ID);
    }

    @Test
    void aFailingReleaseNeverMasksTheOriginalException() throws Exception {
        freshClaim();
        respond(503, null);
        doThrow(new IllegalStateException("db down")).when(repository).release(JOB_ID);

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(TransientDispatchException.class)
                .hasMessageContaining("503");
    }

    @Test
    void simulacro_jenkinsGraderPath_scoresDecimalPointsCorrectly() throws Exception {
        freshClaim();
        respond(201, BASE + "/queue/item/77/");

        final DispatchReceipt receipt = grader.dispatch(job(), TARGET);
        assertThat(receipt).isNotNull();
        assertThat(receipt.workflowRunId()).isEqualTo("jenkins:team/grade#9");

        // Decimal points configuration simulation on the Jenkins execution path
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
}
