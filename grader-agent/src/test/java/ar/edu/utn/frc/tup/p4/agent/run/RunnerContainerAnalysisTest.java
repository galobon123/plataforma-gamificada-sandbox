package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.inOrder;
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
import com.github.dockerjava.api.command.KillContainerCmd;
import com.github.dockerjava.api.command.LogContainerCmd;
import com.github.dockerjava.api.command.RemoveContainerCmd;
import com.github.dockerjava.api.command.StartContainerCmd;
import com.github.dockerjava.api.command.WaitContainerCmd;
import com.github.dockerjava.api.command.WaitContainerResultCallback;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.StreamType;
import com.github.dockerjava.api.model.WaitResponse;
import com.github.dockerjava.transport.DockerHttpClient;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.InOrder;

/** The lifecycle of an analysis container: no stdin, same supervision as the JUnit runner. */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class RunnerContainerAnalysisTest {

    private static final String IMAGE = "registry.example/pmd@sha256:" + "ab".repeat(32);
    private static final Path INPUT = Path.of("/work/run-1/input").toAbsolutePath();
    private static final Path OUTPUT = Path.of("/work/run-1/output").toAbsolutePath();

    private final DockerClient control = mock(DockerClient.class);
    private final DockerClient waiter = mock(DockerClient.class);
    private final DockerHttpClient raw = mock(DockerHttpClient.class);
    private final CreateContainerCmd create = mock(CreateContainerCmd.class, RETURNS_SELF);
    private final StartContainerCmd start = mock(StartContainerCmd.class);
    private final KillContainerCmd kill = mock(KillContainerCmd.class);
    private final RemoveContainerCmd remove = mock(RemoveContainerCmd.class, RETURNS_SELF);
    private final InspectContainerCmd inspect = mock(InspectContainerCmd.class);
    private final LogContainerCmd logs = mock(LogContainerCmd.class, RETURNS_SELF);
    private final RunnerContainer container = new RunnerContainer(new DockerEngine(control, waiter, raw), Duration.ZERO,
            new PrintStream(new java.io.ByteArrayOutputStream(), true, StandardCharsets.UTF_8));

    private AnalysisJob job() {
        return new AnalysisJob(new AnalysisSettings(IMAGE, new RunnerLimits(1, 512, 128, 1), 20, 300, "job-7"), INPUT, OUTPUT);
    }

    @BeforeEach
    void aDaemonThatAnswers() {
        when(control.createContainerCmd(anyString())).thenReturn(create);
        when(control.startContainerCmd(anyString())).thenReturn(start);
        when(control.killContainerCmd(anyString())).thenReturn(kill);
        when(control.removeContainerCmd(anyString())).thenReturn(remove);
        when(control.inspectContainerCmd(anyString())).thenReturn(inspect);
        when(control.logContainerCmd(anyString())).thenReturn(logs);
        inspectReports(false);
        exitsWith(0);
        when(logs.exec(any(LogCollector.class))).thenAnswer(invocation -> {
            LogCollector collector = invocation.getArgument(0);
            collector.onNext(new Frame(StreamType.STDERR, "err\n".getBytes(StandardCharsets.UTF_8)));
            collector.onComplete();
            return collector;
        });
    }

    @Test
    void theContainerStartsWithoutAnyAttachAndIsRemovedLast() throws RunException {
        RunnerRun run = container.runAnalysis(job());

        assertThat(run.outcome()).isEqualTo(new RunnerOutcome.Exited(0));
        assertThat(run.evidence().stderr()).isEqualTo("err\n");
        verifyNoInteractions(raw);
        InOrder order = inOrder(create, start, remove);
        order.verify(create).exec();
        order.verify(start).exec();
        order.verify(remove).exec();
        verify(create).withName(org.mockito.ArgumentMatchers.startsWith("grader-job-7-"));
        verify(kill, never()).exec();
    }

    @Test
    void theImageMustBePinnedByDigest() {
        AnalysisJob loose = new AnalysisJob(new AnalysisSettings("pmd:latest", new RunnerLimits(1, 512, 128, 1), 20, 300, "j"),
                INPUT, OUTPUT);

        assertThatThrownBy(() -> container.runAnalysis(loose)).isInstanceOf(RunException.class).hasMessageContaining("pinned");
        verifyNoInteractions(control, waiter, raw);
    }

    @Test
    void pastTheDeadlineTheContainerIsKilledAndRemoved() throws RunException {
        WaitContainerCmd wait = mock(WaitContainerCmd.class);
        when(waiter.waitContainerCmd(anyString())).thenReturn(wait);
        when(wait.exec(any())).thenAnswer(invocation -> invocation.getArgument(0));

        RunnerRun run = container.runAnalysis(job());

        assertThat(run.outcome()).isEqualTo(new RunnerOutcome.TimedOut());
        InOrder order = inOrder(kill, remove);
        order.verify(kill).exec();
        order.verify(remove).exec();
    }

    @Test
    void theMemoryKillIsReportedAsOom() throws RunException {
        exitsWith(137);
        inspectReports(true);

        assertThat(container.runAnalysis(job()).outcome()).isEqualTo(new RunnerOutcome.OomKilled());
    }

    @Test
    void aNonZeroExitIsReportedWithItsCode() throws RunException {
        exitsWith(1);

        assertThat(container.runAnalysis(job()).outcome()).isEqualTo(new RunnerOutcome.Exited(1));
    }

    @Test
    void aDaemonFailureOnStartIsARunExceptionAndTheContainerIsStillRemoved() {
        when(start.exec()).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> container.runAnalysis(job())).isInstanceOf(RunException.class);
        verify(remove).exec();
    }

    private void inspectReports(boolean oomKilled) {
        InspectContainerResponse response = mock(InspectContainerResponse.class);
        InspectContainerResponse.ContainerState state = mock(InspectContainerResponse.ContainerState.class);
        when(state.getOOMKilled()).thenReturn(oomKilled);
        when(response.getState()).thenReturn(state);
        when(inspect.exec()).thenReturn(response);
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
}
