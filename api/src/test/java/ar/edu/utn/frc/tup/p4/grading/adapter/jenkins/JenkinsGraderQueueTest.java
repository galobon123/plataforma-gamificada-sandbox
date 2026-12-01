package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.adapter.jenkins.JenkinsDispatchRepository.Dispatch;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.DispatchInProgressException;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.IssuedJobToken;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenIssuer;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The queue item is followed until Jenkins gives it a build number, within a bounded wait. */
@ExtendWith(MockitoExtension.class)
class JenkinsGraderQueueTest {

    private static final String BASE = "https://jenkins.example";
    private static final long JOB_ID = 42L;
    /** Destination argument of the target-based port; the dispatch resolves its endpoint from it. */
    private static final PipelineTarget TARGET = new PipelineTarget(
            1L, "jenkins", PipelineTargetKind.JENKINS, "org/tests", "team/grade", "main",
            "https://jenkins.example.edu", "env:JENKINS_API_TOKEN", null, null, true, false, null, null, "test");
    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");
    private static final String WAITING = "{\"cancelled\":false,\"why\":\"Waiting for next available executor\"}";
    private static final Duration QUEUE_WAIT = Duration.ofSeconds(3);

    @Mock
    private HttpClient http;
    @Mock
    private JenkinsDispatchRepository repository;
    @Mock
    private JobTokenIssuer issuer;

    private Instant now = T0;
    private final List<Duration> sleeps = new ArrayList<>();
    private final List<String> urls = new ArrayList<>();
    private final Deque<HttpResponse<String>> polls = new ArrayDeque<>();
    private JenkinsGrader grader;
    private ListAppender<ILoggingEvent> logs;

    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(final ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };

    /** Pausing only moves the clock, so no test really sleeps. */
    private final JenkinsHttp.QueueClock queueClock = new JenkinsHttp.QueueClock() {
        @Override
        public Clock clock() {
            return clock;
        }

        @Override
        public void sleep(final Duration duration) {
            sleeps.add(duration);
            now = now.plus(duration);
        }
    };

    private final TransactionOperations transactions = new TransactionOperations() {
        @Override
        public <T> T execute(final TransactionCallback<T> action) {
            return action.doInTransaction(null);
        }
    };

    @BeforeEach
    void setUp() throws Exception {
        grader = grader(QUEUE_WAIT);
        lenient().when(issuer.issue(JOB_ID))
                .thenReturn(new IssuedJobToken("job-token", "jti", Instant.parse("2031-01-01T00:00:00Z")));
        lenient().when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(i -> {
            final String url = i.getArgument(0, HttpRequest.class).uri().toString();
            urls.add(url);
            if (url.endsWith("/buildWithParameters")) {
                return response(201, null, BASE + "/queue/item/77/");
            }
            if (url.contains("/queue/cancelItem")) {
                return response(204, null, null);
            }
            return polls.isEmpty() ? response(200, WAITING, null) : polls.poll();
        });
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(JenkinsHttp.class)).addAppender(logs);
    }

    private JenkinsGrader grader(final Duration queueWait) {
        final JenkinsProperties props = new JenkinsProperties(BASE, "grade", "bot", "api-token", false);
        return new JenkinsGrader(new JenkinsHttp(http, new JenkinsTimeouts(Duration.ofSeconds(5),
                Duration.ofSeconds(10), queueWait, Duration.ofMillis(500), Duration.ofMinutes(3)), queueClock),
                new PropertiesJenkinsEndpointResolver(props), repository, issuer, transactions);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(JenkinsHttp.class)).detachAppender(logs);
    }

    private static HttpResponse<String> response(final int status, final String body, final String location) {
        @SuppressWarnings("unchecked")
        final HttpResponse<String> r = mock(HttpResponse.class);
        lenient().when(r.statusCode()).thenReturn(status);
        lenient().when(r.body()).thenReturn(body);
        lenient().when(r.headers()).thenReturn(HttpHeaders.of(
                location == null ? Map.of() : Map.of("Location", List.of(location)), (a, b) -> true));
        return r;
    }

    private static HttpResponse<String> started(final int number) {
        return response(200, "{\"cancelled\":false,\"executable\":{\"number\":" + number
                + ",\"url\":\"" + TARGET.baseUrl() + JenkinsResponses.jobPath(TARGET.workflow())
                + "/" + number + "/\"}}", null);
    }

    private void freshClaim() {
        when(repository.insertIfAbsent(JOB_ID, TARGET.baseUrl(), TARGET.workflow())).thenReturn(true);
        when(repository.saveQueueItem(JOB_ID, 77L)).thenReturn(true);
    }

    private void storedDispatch(final Integer buildNumber) {
        lenient().when(repository.find(JOB_ID))
                .thenReturn(Optional.of(new Dispatch(TARGET.baseUrl(), TARGET.workflow(), 77L, buildNumber)));
    }

    private static GradingJob job() {
        return GradingJob.pending(JOB_ID, UUID.randomUUID());
    }

    private long triggers() {
        return urls.stream().filter(u -> u.endsWith("/buildWithParameters")).count();
    }

    @Test
    void anItemThatStartsOnTheFirstPollGivesTheBuildIdentity() {
        freshClaim();
        polls.add(started(7));

        assertThat(grader.dispatch(job(), TARGET).workflowRunId()).isEqualTo("jenkins:team/grade#7");

        assertThat(urls).containsExactly(
                TARGET.baseUrl() + JenkinsResponses.jobPath(TARGET.workflow()) + "/buildWithParameters",
                TARGET.baseUrl() + "/queue/item/77/api/json");
        verify(repository).saveBuildNumber(JOB_ID, 7);
        assertThat(sleeps).isEmpty();
    }

    @Test
    void anItemThatStartsOnTheThirdPollWaitsBetweenPolls() {
        freshClaim();
        polls.add(response(200, WAITING, null));
        polls.add(response(200, WAITING, null));
        polls.add(started(8));

        assertThat(grader.dispatch(job(), TARGET).workflowRunId()).isEqualTo("jenkins:team/grade#8");

        assertThat(urls).filteredOn(u -> u.contains("/queue/item/77/api/json")).hasSize(3);
        assertThat(sleeps).containsExactly(Duration.ofMillis(500), Duration.ofMillis(500));
        verify(repository).saveBuildNumber(JOB_ID, 8);
    }

    @Test
    void anItemNotStartedWithinTheQueueWaitIsTransientAndFiresNoSecondBuild() {
        freshClaim();
        when(repository.queuedAt(JOB_ID)).thenReturn(T0);

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET))
                .isInstanceOfSatisfying(DispatchInProgressException.class, failure ->
                        assertThat(failure.getWaitDuration()).isEqualTo(Duration.ofMillis(500)));
        assertThat(Duration.between(T0, now)).isEqualTo(QUEUE_WAIT);

        storedDispatch(null);
        polls.add(started(7));
        assertThat(grader.dispatch(job(), TARGET).workflowRunId()).isEqualTo("jenkins:team/grade#7");

        assertThat(triggers()).isEqualTo(1);
        verify(issuer).issue(JOB_ID);
        verify(repository, never()).release(JOB_ID);
    }

    @Test
    void aCancelledItemIsPermanent() {
        storedDispatch(null);
        polls.add(response(200, "{\"cancelled\":true}", null));

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(PermanentDispatchException.class)
                .hasMessageContaining("cancelled");
        verify(repository, never()).saveBuildNumber(any(Long.class), any(Integer.class));
    }

    @Test
    void aDeletedItemWithoutNumberGivesANullReceiptAndAWarning() {
        storedDispatch(null);
        polls.add(response(404, "", null));

        assertThat(grader.dispatch(job(), TARGET).workflowRunId()).isNull();

        assertThat(logs.list).anyMatch(e -> e.getLevel() == Level.WARN
                && e.getFormattedMessage().contains(String.valueOf(JOB_ID)));
    }

    @Test
    void anItemOlderThanTheMaxQueueAgeIsCancelledThenPermanent() {
        storedDispatch(null);
        when(repository.queuedAt(JOB_ID)).thenReturn(T0.minus(Duration.ofMinutes(4)));

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(PermanentDispatchException.class);

        assertThat(urls).contains(TARGET.baseUrl() + "/queue/cancelItem?id=77");
        verify(issuer).revoke(JOB_ID);
    }

    @Test
    void aSecondDispatchWithAStoredNumberMakesNoHttpCall() throws Exception {
        storedDispatch(9);

        assertThat(grader.dispatch(job(), TARGET).workflowRunId()).isEqualTo("jenkins:team/grade#9");

        verify(http, never()).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }

    @Test
    void theWaitNeverOvershootsTheQueueWait() {
        grader = grader(Duration.ofMillis(1200));
        storedDispatch(null);
        when(repository.queuedAt(JOB_ID)).thenReturn(T0);

        assertThatThrownBy(() -> grader.dispatch(job(), TARGET)).isInstanceOf(DispatchInProgressException.class);

        assertThat(sleeps).containsExactly(Duration.ofMillis(500), Duration.ofMillis(500), Duration.ofMillis(200));
    }
}
