package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.grading.domain.GradingJob;
import ar.edu.utn.frc.tup.p4.grading.domain.port.CredentialResolver;
import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.IssuedJobToken;
import ar.edu.utn.frc.tup.p4.security.agent.jobtoken.JobTokenIssuer;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionOperations;

/** The destination given to the dispatch wins over app.jenkins.* and over the register. */
class JenkinsGraderTargetTest {

    private static final long JOB_ID = 5L;
    /** Destination argument of the target-based port; it wins over the properties and the register. */
    private static final PipelineTarget TARGET = new PipelineTarget(
            1L, "jenkins", PipelineTargetKind.JENKINS, "org/tests", "team/grade", "main",
            "https://target.example", "env:JENKINS_TARGET_TOKEN", null, null, true, false, null, null, "test");

    @Test
    void theDestinationArgumentWinsOverThePropertiesAndTheRegister() throws Exception {
        final HttpClient http = mock(HttpClient.class);
        final HttpResponse<String> response = mock(HttpResponse.class);
        final HttpResponse<String> started = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(201);
        when(response.headers()).thenReturn(HttpHeaders.of(
                Map.of("Location", List.of("https://target.example/queue/item/8/")), (a, b) -> true));
        when(started.statusCode()).thenReturn(200);
        when(started.body()).thenReturn("{\"executable\":{\"number\":3}}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenAnswer(i ->
                i.getArgument(0, HttpRequest.class).uri().getPath().endsWith("/api/json") ? started : response);
        final PipelineTargets targets = mock(PipelineTargets.class);
        when(targets.findAll()).thenReturn(List.of(new PipelineTarget(2L, "jenkins", PipelineTargetKind.JENKINS,
                "jenkins/jenkins", "team/grade", "-", "https://target.example", "env:JENKINS_TARGET_TOKEN", null,
                null, true, false, null, null, null)));
        final CredentialResolver credentials = mock(CredentialResolver.class);
        when(credentials.resolve("env:JENKINS_TARGET_TOKEN")).thenReturn("target-bot:target-token");
        final JenkinsProperties props = new JenkinsProperties("https://props.example", "grade", "props-bot",
                "props-token", false);
        final JenkinsDispatchRepository repository = mock(JenkinsDispatchRepository.class);
        when(repository.insertIfAbsent(JOB_ID, "https://target.example", "team/grade")).thenReturn(true);
        when(repository.saveQueueItem(JOB_ID, 8L)).thenReturn(true);
        final JobTokenIssuer issuer = mock(JobTokenIssuer.class);
        when(issuer.issue(JOB_ID)).thenReturn(new IssuedJobToken("job-token", "jti", Instant.parse("2030-01-01T00:00:00Z")));
        final TransactionOperations direct = new TransactionOperations() {
            @Override
            public <T> T execute(final org.springframework.transaction.support.TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
        final JenkinsGrader grader = new JenkinsGrader(new JenkinsHttp(http, new JenkinsTimeouts(
                Duration.ofSeconds(5), Duration.ofSeconds(10), Duration.ofSeconds(3), Duration.ofMillis(500),
                Duration.ofMinutes(3)), Clock::systemUTC),
                new PipelineTargetJenkinsEndpointResolver(targets, credentials,
                        new PropertiesJenkinsEndpointResolver(props)), repository, issuer, direct);

        grader.dispatch(GradingJob.pending(JOB_ID, UUID.randomUUID()), TARGET);

        final ArgumentCaptor<HttpRequest> sent = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http, org.mockito.Mockito.atLeastOnce()).send(sent.capture(), any(HttpResponse.BodyHandler.class));
        final HttpRequest trigger = sent.getAllValues().get(0);
        assertThat(trigger.uri().toString()).isEqualTo("https://target.example/job/team/job/grade/buildWithParameters");
        assertThat(trigger.headers().firstValue("Authorization")).contains("Basic " + Base64.getEncoder()
                .encodeToString("target-bot:target-token".getBytes(StandardCharsets.UTF_8)));
        verify(repository).insertIfAbsent(JOB_ID, "https://target.example", "team/grade");
    }
}
