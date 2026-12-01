package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.grading.adapter.jenkins.JenkinsDispatchRepository.Dispatch;
import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.JenkinsEndpointResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PermanentDispatchException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.target.CredentialUnavailableException;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenIssuer;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

/**
 * A job that already has a dispatch keeps its Jenkins: resuming and cancelling it never
 * depend on the current destination being resolvable.
 */
class JenkinsGraderStoredEndpointTest {

    private static final long JOB_ID = 9L;
    /** Destination argument of the target-based port; a stored dispatch wins over it. */
    private static final PipelineTarget TARGET = new PipelineTarget(
            1L, "jenkins", PipelineTargetKind.JENKINS, "org/tests", "team/grade", "main",
            "https://jenkins.example.edu", "env:JENKINS_API_TOKEN", null, null, true, false, null, null, "test");
    private static final String STORED = "https://stored.example";
    private static final Dispatch QUEUED = new Dispatch(STORED, "team/grade", 77L, null);

    private final HttpClient http = mock(HttpClient.class);
    private final PipelineTargets targets = mock(PipelineTargets.class);
    private final CredentialResolver credentials = mock(CredentialResolver.class);
    private final JenkinsDispatchRepository repository = mock(JenkinsDispatchRepository.class);
    private final JobTokenIssuer issuer = mock(JobTokenIssuer.class);
    private JenkinsGrader grader;

    private static PipelineTarget jenkins(final long id, final String url, final String credential,
                                          final boolean active) {
        return new PipelineTarget(id, "jenkins-" + id, PipelineTargetKind.JENKINS, "jenkins/jenkins", "team/grade",
                "-", url, credential, null, null, active, false, null, null, null);
    }

    private static String basic(final String secret) {
        return "Basic " + Base64.getEncoder().encodeToString(secret.getBytes(StandardCharsets.UTF_8));
    }

    @BeforeEach
    void setUp() throws Exception {
        when(credentials.resolve("env:JENKINS_STORED_TOKEN")).thenReturn("stored-bot:stored-token");
        when(credentials.resolve("env:JENKINS_OTHER_TOKEN")).thenReturn("other-bot:other-token");
        final HttpResponse<String> started = mock(HttpResponse.class);
        when(started.statusCode()).thenReturn(200);
        when(started.body()).thenReturn("{\"executable\":{\"number\":4}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(started);
        when(repository.find(JOB_ID)).thenReturn(Optional.of(QUEUED));
        when(repository.queuedAt(JOB_ID)).thenReturn(Instant.now());
        grader = grader(new PipelineTargetJenkinsEndpointResolver(targets, credentials, null));
    }

    private JenkinsGrader grader(final JenkinsEndpointResolver resolver) {
        final TransactionOperations direct = new TransactionOperations() {
            @Override
            public <T> T execute(final TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
        return new JenkinsGrader(new JenkinsHttp(http, new JenkinsTimeouts(Duration.ofSeconds(5),
                Duration.ofSeconds(10), Duration.ofSeconds(3), Duration.ofMillis(500), Duration.ofMinutes(3)),
                Clock::systemUTC), resolver, repository, issuer, direct);
    }

    private HttpRequest firstRequest() throws Exception {
        final ArgumentCaptor<HttpRequest> sent = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, atLeastOnce()).send(sent.capture(), any(HttpResponse.BodyHandler.class));
        return sent.getAllValues().get(0);
    }

    private void assertKeepsTheStoredJenkins() throws Exception {
        assertThat(grader.dispatch(GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET).workflowRunId())
                .isEqualTo("jenkins:team/grade#4");
        final HttpRequest follow = firstRequest();
        assertThat(follow.uri().toString()).isEqualTo(STORED + "/queue/item/77/api/json");
        assertThat(follow.headers().firstValue("Authorization")).contains(basic("stored-bot:stored-token"));
        verify(repository, never()).insertIfAbsent(any(Long.class), any(), any());
    }

    @Test
    void resumingKeepsTheStoredJenkinsWhenTwoDestinationsAreActive() throws Exception {
        when(targets.findAll()).thenReturn(List.of(jenkins(1, STORED, "env:JENKINS_STORED_TOKEN", true),
                jenkins(2, "https://other.example", "env:JENKINS_OTHER_TOKEN", true)));

        assertKeepsTheStoredJenkins();
    }

    @Test
    void resumingKeepsTheStoredJenkinsWhenNoDestinationIsActive() throws Exception {
        when(targets.findAll()).thenReturn(List.of(jenkins(1, STORED, "env:JENKINS_STORED_TOKEN", false)));

        assertKeepsTheStoredJenkins();
    }

    @Test
    void resumingKeepsTheStoredJenkinsWhenTheCurrentCredentialIsBroken() throws Exception {
        when(credentials.resolve("env:JENKINS_BROKEN_TOKEN")).thenThrow(new CredentialUnavailableException("X"));
        when(targets.findAll()).thenReturn(List.of(jenkins(1, STORED, "env:JENKINS_STORED_TOKEN", false),
                jenkins(2, "https://other.example", "env:JENKINS_BROKEN_TOKEN", true)));

        assertKeepsTheStoredJenkins();
    }

    @Test
    void theCurrentDestinationIsNotLookedUpForAJobWithAStoredDispatch() {
        final JenkinsEndpointResolver resolver = mock(JenkinsEndpointResolver.class);
        when(resolver.resolveStored(STORED, "team/grade")).thenReturn(
                new ar.edu.utn.frc.tup.p4.grading.domain.JenkinsEndpoint(STORED, "team/grade", "b", "t"));

        grader(resolver).dispatch(GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET);

        verify(resolver, never()).resolve(any());
    }

    @Test
    void cancelKeepsTheStoredJenkinsWhenTheCurrentConfigurationIsAmbiguous() throws Exception {
        when(repository.find(JOB_ID)).thenReturn(Optional.of(new Dispatch(STORED, "team/grade", 77L, 4)));
        when(targets.findAll()).thenReturn(List.of(jenkins(1, STORED, "env:JENKINS_STORED_TOKEN", true),
                jenkins(2, "https://other.example", "env:JENKINS_OTHER_TOKEN", true)));

        grader.cancel(JOB_ID, TARGET);

        final HttpRequest stop = firstRequest();
        assertThat(stop.uri().toString()).isEqualTo(STORED + "/job/team/job/grade/4/stop");
        assertThat(stop.headers().firstValue("Authorization")).contains(basic("stored-bot:stored-token"));
    }

    @Test
    void whenTheStoredEndpointCannotBeResolvedItFailsWithoutUsingAnotherJenkins() throws Exception {
        when(targets.findAll()).thenReturn(List.of(jenkins(2, "https://other.example", "env:JENKINS_OTHER_TOKEN", true)));

        assertThatThrownBy(() -> grader.dispatch(GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET))
                .isInstanceOf(PermanentDispatchException.class).hasMessageContaining("stored URL");
        verify(http, never()).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));
    }
}
