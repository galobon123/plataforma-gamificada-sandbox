package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.agent.RunnerOutcome;
import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.command.InspectContainerCmd;
import com.github.dockerjava.api.command.InspectContainerResponse;
import com.github.dockerjava.api.command.LogContainerCmd;
import com.github.dockerjava.api.command.RemoveContainerCmd;
import com.github.dockerjava.api.command.StartContainerCmd;
import com.github.dockerjava.api.command.WaitContainerCmd;
import com.github.dockerjava.api.command.WaitContainerResultCallback;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.StreamType;
import com.github.dockerjava.api.model.WaitResponse;
import com.github.dockerjava.transport.DockerHttpClient;
import com.github.dockerjava.transport.DockerHttpClient.Request;
import com.github.dockerjava.transport.DockerHttpClient.Response;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** A container behind the layer 1 supervisor, against a simulated daemon. */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class RunnerContainerSupervisedTest {

    private static final String IMAGE = "registry.example/node22-vitest@sha256:" + "cd".repeat(32);
    private static final SupervisedJob JOB = new SupervisedJob(IMAGE, new RunnerLimits(2, 512, 128, 60), "job-42");
    private static final byte[] STDIN = "nonce\n3\nabcTAR".getBytes(StandardCharsets.US_ASCII);

    private final DockerClient control = mock(DockerClient.class);
    private final DockerClient waiter = mock(DockerClient.class);
    private final DockerHttpClient raw = mock(DockerHttpClient.class);
    private final CreateContainerCmd create = mock(CreateContainerCmd.class, RETURNS_SELF);
    private final StartContainerCmd start = mock(StartContainerCmd.class);
    private final RemoveContainerCmd remove = mock(RemoveContainerCmd.class, RETURNS_SELF);
    private final InspectContainerCmd inspect = mock(InspectContainerCmd.class);
    private final LogContainerCmd logs = mock(LogContainerCmd.class, RETURNS_SELF);
    private final AtomicReference<byte[]> stdinSeen = new AtomicReference<>();

    private final RunnerContainer container = new RunnerContainer(new DockerEngine(control, waiter, raw),
            Duration.ZERO, new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));

    @BeforeEach
    void aDaemonThatAnswers() throws IOException {
        when(control.createContainerCmd(anyString())).thenReturn(create);
        when(control.startContainerCmd(anyString())).thenReturn(start);
        when(control.removeContainerCmd(anyString())).thenReturn(remove);
        when(control.inspectContainerCmd(anyString())).thenReturn(inspect);
        when(control.logContainerCmd(anyString())).thenReturn(logs);
        when(raw.execute(any(Request.class))).thenAnswer(invocation -> {
            Request request = invocation.getArgument(0);
            stdinSeen.set(request.hijackedInput().readAllBytes());
            return mock(Response.class);
        });
        InspectContainerResponse response = mock(InspectContainerResponse.class);
        InspectContainerResponse.ContainerState state = mock(InspectContainerResponse.ContainerState.class);
        when(state.getOOMKilled()).thenReturn(false);
        when(response.getState()).thenReturn(state);
        when(inspect.exec()).thenReturn(response);
        exitsWith(0);
        logsAre("envelope");
    }

    @Test
    void sendsTheInputOnStdinAndReturnsTheOutputWhole() throws RunException {
        RunnerRun run = container.runSupervised(JOB, STDIN);

        assertThat(stdinSeen.get()).isEqualTo(STDIN);
        assertThat(run.outcome()).isEqualTo(new RunnerOutcome.Exited(0));
        assertThat(run.evidence().stdout()).isEqualTo("envelope");
    }

    @Test
    void keepsTheEnvelopeBeyondTheSizeOfTheEvidenceOfAJavaRun() throws RunException {
        logsAre("x".repeat(RunnerContainer.EVIDENCE_BYTES * 2));

        RunnerRun run = container.runSupervised(JOB, STDIN);

        assertThat(run.evidence().stdout()).hasSize(RunnerContainer.EVIDENCE_BYTES * 2);
        assertThat(run.evidence().truncated()).isFalse();
    }

    @Test
    void theSupervisorExitCodesAreNotAFailureOfTheRun() throws RunException {
        exitsWith(45);

        assertThat(container.runSupervised(JOB, STDIN).outcome()).isEqualTo(new RunnerOutcome.Exited(45));
    }

    @Test
    void aContainerKilledByTheKernelForMemoryIsOomKilled() throws RunException {
        exitsWith(137);
        InspectContainerResponse response = mock(InspectContainerResponse.class);
        InspectContainerResponse.ContainerState state = mock(InspectContainerResponse.ContainerState.class);
        when(state.getOOMKilled()).thenReturn(true);
        when(response.getState()).thenReturn(state);
        when(inspect.exec()).thenReturn(response);

        assertThat(container.runSupervised(JOB, STDIN).outcome()).isEqualTo(new RunnerOutcome.OomKilled());
    }

    @Test
    void theContainerIsAlwaysRemoved() throws RunException {
        container.runSupervised(JOB, STDIN);

        verify(remove).exec();
    }

    @Test
    void anImageNotPinnedByDigestIsRefusedBeforeTouchingTheDaemon() {
        SupervisedJob loose = new SupervisedJob("node22-vitest:latest", JOB.limits(), "h");

        assertThatThrownBy(() -> container.runSupervised(loose, STDIN))
                .isInstanceOf(RunException.class).hasMessageContaining("pinned");
        verifyNoInteractions(control, waiter, raw);
    }

    @Test
    void aCreateFailureIsADaemonFailureAndStillRemoves() {
        when(create.exec()).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> container.runSupervised(JOB, STDIN))
                .isInstanceOf(RunException.class).hasMessageContaining("create");
        verify(start, never()).exec();
        verify(remove).exec();
    }

    @Test
    void aRunnerThatOnlyKnowsTheJavaRunnerAnswersThatItDoesNotRunSupervisedImages() {
        ContainerRunner javaOnly = (job, stdin) -> null;

        assertThatThrownBy(() -> javaOnly.runSupervised(JOB, STDIN))
                .isInstanceOf(RunException.class).hasMessageContaining("supervisor");
    }

    private void exitsWith(int status) {
        WaitContainerCmd wait = mock(WaitContainerCmd.class);
        when(waiter.waitContainerCmd(anyString())).thenReturn(wait);
        when(wait.exec(any())).thenAnswer(invocation -> {
            WaitContainerResultCallback callback = invocation.getArgument(0);
            WaitResponse response = mock(WaitResponse.class);
            when(response.getStatusCode()).thenReturn(status);
            callback.onNext(response);
            callback.onComplete();
            return callback;
        });
    }

    private void logsAre(String stdout) {
        when(logs.exec(any(LogCollector.class))).thenAnswer(invocation -> {
            LogCollector collector = invocation.getArgument(0);
            collector.onNext(new Frame(StreamType.STDOUT, stdout.getBytes(StandardCharsets.UTF_8)));
            collector.onComplete();
            return collector;
        });
    }
}
