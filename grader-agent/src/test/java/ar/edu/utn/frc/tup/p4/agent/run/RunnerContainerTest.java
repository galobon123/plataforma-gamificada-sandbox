package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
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

import ar.edu.utn.frc.tup.p4.agent.Agent;
import ar.edu.utn.frc.tup.p4.agent.RunnerOutcome;
import ar.edu.utn.frc.tup.p4.agent.credential.JobTokenCredentialProvider;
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
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.exception.NotModifiedException;
import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.Frame;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.RestartPolicy;
import com.github.dockerjava.api.model.StreamType;
import com.github.dockerjava.api.model.Ulimit;
import com.github.dockerjava.api.model.WaitResponse;
import com.github.dockerjava.transport.DockerHttpClient;
import com.github.dockerjava.transport.DockerHttpClient.Request;
import com.github.dockerjava.transport.DockerHttpClient.Response;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

/** The lifecycle of the runner container against a simulated daemon (HU-3.2-T3, T5). */
@Timeout(value = 20, unit = TimeUnit.SECONDS)
class RunnerContainerTest {

    private static final String IMAGE = "registry.example/runner@sha256:" + "ab".repeat(32);
    private static final Path INPUT = Path.of("/work/run-1/input").toAbsolutePath();
    private static final Path OUTPUT = Path.of("/work/run-1/output").toAbsolutePath();
    private static final RunnerLimits LIMITS = new RunnerLimits(1.5, 512, 100, 1);
    private static final byte[] STDIN = "hidden-tests-tar".getBytes(StandardCharsets.US_ASCII);

    private final DockerClient control = mock(DockerClient.class);
    private final DockerClient waiter = mock(DockerClient.class);
    private final DockerHttpClient raw = mock(DockerHttpClient.class);
    private final CreateContainerCmd create = mock(CreateContainerCmd.class, RETURNS_SELF);
    private final StartContainerCmd start = mock(StartContainerCmd.class);
    private final KillContainerCmd kill = mock(KillContainerCmd.class);
    private final RemoveContainerCmd remove = mock(RemoveContainerCmd.class, RETURNS_SELF);
    private final InspectContainerCmd inspect = mock(InspectContainerCmd.class);
    private final LogContainerCmd logs = mock(LogContainerCmd.class, RETURNS_SELF);
    private final Response attachResponse = mock(Response.class);
    private final AtomicReference<byte[]> stdinSeen = new AtomicReference<>();
    private final AtomicReference<String> attachPath = new AtomicReference<>();

    private final ByteArrayOutputStream warningBytes = new ByteArrayOutputStream();
    private final RunnerContainer container = new RunnerContainer(new DockerEngine(control, waiter, raw),
            Duration.ZERO, new PrintStream(warningBytes, true, StandardCharsets.UTF_8));

    private String warnings() {
        return warningBytes.toString(StandardCharsets.UTF_8);
    }

    private RunnerJob job() {
        return new RunnerJob(IMAGE, LIMITS, INPUT, OUTPUT, "job-42");
    }

    @BeforeEach
    void aDaemonThatAnswers() throws IOException {
        when(control.createContainerCmd(anyString())).thenReturn(create);
        when(control.startContainerCmd(anyString())).thenReturn(start);
        when(control.killContainerCmd(anyString())).thenReturn(kill);
        when(control.removeContainerCmd(anyString())).thenReturn(remove);
        when(control.inspectContainerCmd(anyString())).thenReturn(inspect);
        when(control.logContainerCmd(anyString())).thenReturn(logs);
        when(raw.execute(any(Request.class))).thenAnswer(invocation -> {
            Request request = invocation.getArgument(0);
            attachPath.set(request.path());
            stdinSeen.set(request.hijackedInput().readAllBytes());
            return attachResponse;
        });
        inspectReports(false);
        exitsWith(0);
        logsAre(frame(StreamType.STDOUT, "out\n"), frame(StreamType.STDERR, "err\n"));
    }

    @Test
    void theContainerIsHardenedExactlyAsTheContractSays() throws RunException {
        container.run(job(), STDIN);

        HostConfig host = hostConfig();
        assertThat(host.getNetworkMode()).isEqualTo("none");
        assertThat(host.getReadonlyRootfs()).isTrue();
        assertThat(host.getTmpFs()).containsExactly(
                Map.entry("/work", "rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000"));
        assertThat(host.getMemory()).isEqualTo(512L * 1024 * 1024);
        assertThat(host.getMemorySwap()).isEqualTo(host.getMemory());
        assertThat(host.getMemorySwappiness()).isZero();
        assertThat(host.getNanoCPUs()).isEqualTo(1_500_000_000L);
        assertThat(host.getPidsLimit()).isEqualTo(100L);
        assertThat(host.getCapDrop()).containsExactly(Capability.ALL);
        assertThat(host.getCapAdd()).isNullOrEmpty();
        assertThat(host.getSecurityOpts()).containsExactly("no-new-privileges:true");
        assertThat(host.getPrivileged()).isFalse();
        assertThat(host.getAutoRemove()).isFalse();
        assertThat(host.getInit()).isTrue();
        assertThat(host.getRestartPolicy()).isEqualTo(RestartPolicy.noRestart());
        assertThat(host.getUlimits()).containsExactly(new Ulimit("fsize", 33_554_432L, 33_554_432L));
        verify(create).withNetworkDisabled(true);
        verify(create).withUser("1000:1000");
        verify(create).withTty(false);
        verify(create).withStdinOpen(true);
        verify(create).withStdInOnce(true);
        verify(create).withAttachStdin(true);
        verify(create, never()).withEntrypoint(any(String[].class));
    }

    @Test
    void theInputIsMountedReadOnlyAndTheOutputReadWrite() throws RunException {
        container.run(job(), STDIN);

        List<String> binds = new ArrayList<>();
        for (Bind bind : hostConfig().getBinds()) {
            binds.add(bind.getPath() + "->" + bind.getVolume().getPath() + ":" + bind.getAccessMode());
        }
        assertThat(binds).containsExactly(INPUT + "->/input:ro", OUTPUT + "->/output:rw");
    }

    @Test
    void theAgentEnvironmentNeverReachesTheContainer() throws RunException {
        container.run(job(), STDIN);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> env = ArgumentCaptor.forClass(List.class);
        verify(create).withEnv(env.capture());
        assertThat(env.getValue()).containsExactly("SUITE_HEAP_MB=352");
        verify(create, never()).withEnv(any(String[].class));
    }

    @Test
    void theJobTokenNeverReachesTheContainer() throws Exception {
        String jobToken = "eyJhbGciOiJSUzI1NiJ9.eyJqb2IiOiJqb2ItMSJ9.c2lnbmF0dXJl";
        Map<String, String> agentEnv = Map.of("GRADER_JOB_ID", "job-1",
                "GRADER_API_BASE_URL", "https://gw.example.org/api/sandbox/public", "GRADER_JOB_TOKEN", jobToken);
        // With the token in the agent env, the runner still gets an empty env
        // and only the input and output binds, so the token has no way in.
        // The container is not built from agentEnv; this proves the channels.
        assertThat(Agent.fromEnvironment(agentEnv::get).credentials()).isInstanceOf(JobTokenCredentialProvider.class);

        container.run(job(), STDIN);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> env = ArgumentCaptor.forClass(List.class);
        verify(create).withEnv(env.capture());
        assertThat(env.getValue()).containsExactly("SUITE_HEAP_MB=352");
        verify(create, never()).withEnv(any(String[].class));
        List<String> binds = new ArrayList<>();
        for (Bind bind : hostConfig().getBinds()) {
            binds.add(bind.getPath() + "->" + bind.getVolume().getPath() + ":" + bind.getAccessMode());
        }
        assertThat(binds).containsExactly(INPUT + "->/input:ro", OUTPUT + "->/output:rw");
    }

    @Test
    void theRunnerGetsTheContractArgumentsAndTheLimitsItMustVerify() throws RunException {
        container.run(job(), STDIN);

        assertThat(command()).containsExactly(
                "--student", "/input", "--suites", "/input/suites.json",
                "--output", "/output", "--output-base", "/output", "--work", "/work",
                "--libs", "/libs/junit-platform-console-standalone-1.10.2.jar:/opt/runner/lib/*",
                "--total-timeout-seconds", "1", "--expect-memory-mb", "512",
                "--expect-pids", "100", "--expect-cpus", "1.5");
    }

    @Test
    void theSuiteHeapIsTheContainerMemoryMinusTheRunnerReserve() {
        assertThat(RunnerSpec.suiteHeapMb(256)).isEqualTo(96);
        assertThat(RunnerSpec.suiteHeapMb(512)).isEqualTo(352);
        assertThat(RunnerSpec.suiteHeapMb(1024)).isEqualTo(864);
    }

    @Test
    void theSuiteHeapNeverGoesBelowTheRunnerMinimum() {
        assertThat(RunnerSpec.suiteHeapMb(160)).isEqualTo(16);
        assertThat(RunnerSpec.suiteHeapMb(64)).isEqualTo(16);
        assertThat(RunnerSpec.suiteHeapMb(1)).isEqualTo(16);
    }

    @Test
    void theHeapBudgetTravelsInTheEnvironmentNotInTheCommandLine() {
        RunnerLimits limits = new RunnerLimits(1.0, 1024, 10, 5);

        assertThat(RunnerSpec.environment(limits)).containsExactly("SUITE_HEAP_MB=864");
        // A runner image pinned before the variable existed rejects unknown flags: the agent must not send one.
        assertThat(RunnerSpec.arguments(limits)).doesNotContain("--suite-heap-mb");
    }

    @Test
    void cpusAreWrittenAsPlainDecimalsTheRunnerParses() {
        assertThat(RunnerSpec.arguments(new RunnerLimits(2.0, 64, 10, 5))).contains("2");
        assertThat(RunnerSpec.arguments(new RunnerLimits(0.25, 64, 10, 5))).contains("0.25");
        assertThat(RunnerSpec.arguments(new RunnerLimits(0.00001, 64, 10, 5))).contains("0.00001");
    }

    @Test
    void theImageMustBePinnedByDigest() {
        for (String image : List.of("runner:latest", "runner", "runner@sha256:abc", "", "runner@sha256:" + "AB".repeat(32),
                "runner@sha256:" + "ab".repeat(32) + "x")) {
            assertThatThrownBy(() -> container.run(new RunnerJob(image, LIMITS, INPUT, OUTPUT, "j"), STDIN))
                    .isInstanceOf(RunException.class)
                    .hasMessageContaining("pinned");
        }
        verifyNoInteractions(control, waiter, raw);
    }

    @Test
    void stdinIsAttachedBeforeStartAndTheContainerIsRemovedLast() throws RunException {
        container.run(job(), STDIN);

        InOrder order = inOrder(create, raw, start, remove);
        order.verify(create).exec();
        order.verify(raw).execute(any(Request.class));
        order.verify(start).exec();
        order.verify(remove).exec();
        assertThat(stdinSeen.get()).isEqualTo(STDIN);
        assertThat(attachPath.get()).startsWith("/v1.44/containers/grader-job-42-")
                .endsWith("/attach?stream=1&stdin=1");
    }

    @Test
    void anExitedRunnerIsReportedWithItsCodeAndOutput() throws RunException {
        exitsWith(3);

        RunnerRun run = container.run(job(), STDIN);

        assertThat(run.outcome()).isEqualTo(new RunnerOutcome.Exited(3));
        assertThat(run.evidence().stdout()).isEqualTo("out\n");
        assertThat(run.evidence().stderr()).isEqualTo("err\n");
        assertThat(run.evidence().truncated()).isFalse();
        verify(kill, never()).exec();
        verify(remove).withForce(true);
        verify(remove).withRemoveVolumes(true);
        verify(remove).exec();
    }

    @Test
    void aStdinThatIsNeverDrainedStillReportsTheOutcomeOfTheContainer() throws RunException {
        // The container died before reading: the attach never reaches the end of stdin.
        when(raw.execute(any(Request.class))).thenReturn(attachResponse);
        exitsWith(3);
        RunnerContainer impatient = new RunnerContainer(new DockerEngine(control, waiter, raw),
                Duration.ZERO, Duration.ofMillis(50), new PrintStream(warningBytes, true, StandardCharsets.UTF_8));

        RunnerRun run = impatient.run(job(), STDIN);

        assertThat(run.outcome()).isEqualTo(new RunnerOutcome.Exited(3));
        assertThat(run.evidence().stdout()).isEqualTo("out\n");
        assertThat(run.evidence().stderr()).isEqualTo("err\n");
        verify(start).exec();
        verify(kill, never()).exec();
        verify(remove).exec();
    }

    @Test
    void theMemoryLimitKillIsReportedAsOom() throws RunException {
        exitsWith(137);
        inspectReports(true);

        assertThat(container.run(job(), STDIN).outcome()).isEqualTo(new RunnerOutcome.OomKilled());
    }

    @Test
    void aCleanExitWinsOverTheOomFlagSoTheResultsAreNotDiscarded() throws RunException {
        // One suite was killed by the cgroup, the runner marked it OOM and finished with 0.
        exitsWith(0);
        inspectReports(true);

        assertThat(container.run(job(), STDIN).outcome()).isEqualTo(new RunnerOutcome.Exited(0));
    }

    @Test
    void aFailedInspectDoesNotTurnAFinishedRunIntoAnError() throws RunException {
        exitsWith(0);
        when(inspect.exec()).thenThrow(new IllegalStateException("daemon hiccup"));

        assertThat(container.run(job(), STDIN).outcome()).isEqualTo(new RunnerOutcome.Exited(0));
    }

    @Test
    void whenTheDeadlinePassesTheContainerIsKilledAndStillRemoved() throws RunException {
        neverExits();

        RunnerRun run = container.run(job(), STDIN);

        assertThat(run.outcome()).isEqualTo(new RunnerOutcome.TimedOut());
        InOrder order = inOrder(kill, remove);
        order.verify(kill).exec();
        order.verify(remove).exec();
    }

    @Test
    void theDeadlineIsTheSuitesTimeoutPlusTheStartupAllowanceAndTheMargin() {
        assertThat(RunnerContainer.STARTUP_ALLOWANCE.plus(RunnerContainer.KILL_MARGIN))
                .isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void aRunnerThatEndedJustBeforeTheKillStillCountsAsTimedOut() throws RunException {
        neverExits();
        when(kill.exec()).thenThrow(new com.github.dockerjava.api.exception.ConflictException("not running"));

        assertThat(container.run(job(), STDIN).outcome()).isEqualTo(new RunnerOutcome.TimedOut());
        verify(remove).exec();
    }

    @Test
    void theContainerIsRemovedWhenStartFails() {
        when(start.exec()).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> container.run(job(), STDIN))
                .isInstanceOf(RunException.class)
                .hasMessage("docker daemon call failed: start")
                .hasCauseInstanceOf(IllegalStateException.class);
        verify(remove).exec();
    }

    @Test
    void theContainerIsRemovedWhenAttachFailsAndNeverStarted() {
        when(raw.execute(any(Request.class))).thenThrow(new IllegalStateException("socket closed"));

        assertThatThrownBy(() -> container.run(job(), STDIN))
                .isInstanceOf(RunException.class)
                .hasMessage("docker daemon call failed: attach");
        verify(start, never()).exec();
        verify(remove).exec();
    }

    @Test
    void theContainerIsRemovedEvenWhenCreateFailsAfterReachingTheDaemon() {
        when(create.exec()).thenThrow(new IllegalStateException("timeout"));

        assertThatThrownBy(() -> container.run(job(), STDIN))
                .isInstanceOf(RunException.class)
                .hasMessage("docker daemon call failed: create");
        verify(remove).exec();
    }

    @Test
    void theContainerIsRemovedWhenReadingTheLogsFails() {
        when(logs.exec(any(LogCollector.class))).thenThrow(new IllegalStateException("boom"));

        assertThatThrownBy(() -> container.run(job(), STDIN))
                .isInstanceOf(RunException.class)
                .hasMessage("docker daemon call failed: logs");
        verify(remove).exec();
    }

    @Test
    void aContainerAlreadyGoneIsNotAnError() {
        when(remove.exec()).thenThrow(new NotFoundException("gone"));

        assertThatCode(() -> container.run(job(), STDIN)).doesNotThrowAnyException();
        assertThat(warnings()).isEmpty();
    }

    @Test
    void aFailedRemovalDoesNotHideTheOutcome() throws RunException {
        when(remove.exec()).thenThrow(new IllegalStateException("busy"));

        assertThat(container.run(job(), STDIN).outcome()).isEqualTo(new RunnerOutcome.Exited(0));
    }

    @Test
    void aFailedRemovalIsReportedWithTheContainerNameButNotTheDaemonMessage() throws RunException {
        when(remove.exec()).thenThrow(new IllegalStateException("daemon-secret-detail"));

        container.run(job(), STDIN);

        assertThat(warnings()).contains("could not remove runner container grader-job-42-")
                .contains("IllegalStateException").doesNotContain("daemon-secret-detail");
    }

    @Test
    void aSuccessfulRemovalReportsNothing() throws RunException {
        container.run(job(), STDIN);

        assertThat(warnings()).isEmpty();
    }

    @Test
    void evidenceKeepsTheTailOfEachStreamAndSaysItWasCut() throws RunException {
        String big = "A".repeat(RunnerContainer.EVIDENCE_BYTES) + "tail-of-stdout";
        logsAre(frame(StreamType.STDOUT, big.substring(0, 40_000)), frame(StreamType.STDOUT, big.substring(40_000)),
                frame(StreamType.STDERR, "short"));

        RunnerRun run = container.run(job(), STDIN);

        assertThat(run.evidence().stdout()).hasSize(RunnerContainer.EVIDENCE_BYTES).endsWith("tail-of-stdout");
        assertThat(run.evidence().stderr()).isEqualTo("short");
        assertThat(run.evidence().truncated()).isTrue();
    }

    @Test
    void theNameAndLabelAreSafeWhateverTheHint() throws RunException {
        container.run(new RunnerJob(IMAGE, LIMITS, INPUT, OUTPUT, "../Job #42 é" + "x".repeat(100)), STDIN);

        ArgumentCaptor<String> name = ArgumentCaptor.forClass(String.class);
        verify(create).withName(name.capture());
        assertThat(name.getValue()).matches("grader-[A-Za-z0-9_.-]{1,40}-[0-9a-f]{8}");
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> labels = ArgumentCaptor.forClass(Map.class);
        verify(create).withLabels(labels.capture());
        assertThat(labels.getValue()).containsEntry("sandbox.component", "grader-agent")
                .extractingByKey("sandbox.job").asString().matches("[A-Za-z0-9_.-]{1,40}");
    }

    @Test
    void everyRunUsesAFreshContainerName() throws RunException {
        container.run(job(), STDIN);
        container.run(job(), STDIN);

        ArgumentCaptor<String> names = ArgumentCaptor.forClass(String.class);
        verify(create, org.mockito.Mockito.times(2)).withName(names.capture());
        assertThat(names.getAllValues()).doesNotHaveDuplicates();
    }

    @Test
    void aTimedOutRunStillReturnsWhatTheContainerPrinted() throws RunException {
        neverExits();

        RunnerRun run = container.run(job(), STDIN);

        assertThat(run.outcome()).isEqualTo(new RunnerOutcome.TimedOut());
        assertThat(run.evidence().stdout()).isEqualTo("out\n");
        assertThat(run.evidence().stderr()).isEqualTo("err\n");
    }

    @Test
    void aKillThatTheDaemonAnswersNotModifiedAlsoCountsAsTimedOut() throws RunException {
        neverExits();
        when(kill.exec()).thenThrow(new NotModifiedException("already stopped"));

        assertThat(container.run(job(), STDIN).outcome()).isEqualTo(new RunnerOutcome.TimedOut());
        verify(remove).exec();
    }

    @Test
    void aKillThatFailsIsAnErrorAndTheContainerIsStillForceRemoved() {
        neverExits();
        when(kill.exec()).thenThrow(new IllegalStateException("daemon gone"));

        assertThatThrownBy(() -> container.run(job(), STDIN))
                .isInstanceOf(RunException.class)
                .hasMessage("docker daemon call failed: kill")
                .hasCauseInstanceOf(IllegalStateException.class);
        verify(remove).withForce(true);
        verify(remove).withRemoveVolumes(true);
        verify(remove).exec();
    }

    @Test
    void aWaitThatCannotBeIssuedIsAnErrorAndTheContainerIsRemoved() {
        when(waiter.waitContainerCmd(anyString())).thenThrow(new IllegalStateException("socket closed"));

        assertThatThrownBy(() -> container.run(job(), STDIN))
                .isInstanceOf(RunException.class)
                .hasMessage("docker daemon call failed: wait");
        verify(remove).exec();
    }

    @Test
    void anInterruptWhileWaitingEndsTheRunAndTheContainerIsRemovedWithTheFlagLifted() {
        WaitContainerCmd wait = mock(WaitContainerCmd.class);
        when(waiter.waitContainerCmd(anyString())).thenReturn(wait);
        when(wait.exec(any())).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return invocation.getArgument(0);
        });
        AtomicReference<Boolean> interruptedDuringRemoval = removalRecordsTheInterruptFlag();

        try {
            assertThatThrownBy(() -> container.run(job(), STDIN))
                    .isInstanceOf(RunException.class)
                    .hasMessage("interrupted while waiting")
                    .hasCauseInstanceOf(InterruptedException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            assertThat(interruptedDuringRemoval.get()).isFalse();
            verify(remove).withForce(true);
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void anInterruptWhileSendingStdinEndsTheRunAndTheContainerIsRemoved() {
        when(start.exec()).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return null;
        });
        AtomicReference<Boolean> interruptedDuringRemoval = removalRecordsTheInterruptFlag();

        try {
            assertThatThrownBy(() -> container.run(job(), STDIN))
                    .isInstanceOf(RunException.class)
                    .hasMessage("interrupted while sending stdin")
                    .hasCauseInstanceOf(InterruptedException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            assertThat(interruptedDuringRemoval.get()).isFalse();
            verify(remove).exec();
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void anInterruptWhileReadingTheLogsEndsTheRunAndTheContainerIsRemoved() {
        when(logs.exec(any(LogCollector.class))).thenAnswer(invocation -> {
            Thread.currentThread().interrupt();
            return invocation.getArgument(0);
        });
        AtomicReference<Boolean> interruptedDuringRemoval = removalRecordsTheInterruptFlag();

        try {
            assertThatThrownBy(() -> container.run(job(), STDIN))
                    .isInstanceOf(RunException.class)
                    .hasMessage("interrupted while reading logs")
                    .hasCauseInstanceOf(InterruptedException.class);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            assertThat(interruptedDuringRemoval.get()).isFalse();
            verify(remove).exec();
        } finally {
            Thread.interrupted();
        }
    }

    // The removal talks to the daemon: with the flag set, that call would be aborted at once.
    private AtomicReference<Boolean> removalRecordsTheInterruptFlag() {
        AtomicReference<Boolean> seen = new AtomicReference<>();
        when(remove.exec()).thenAnswer(invocation -> {
            seen.set(Thread.currentThread().isInterrupted());
            return null;
        });
        return seen;
    }

    private HostConfig hostConfig() {
        ArgumentCaptor<HostConfig> host = ArgumentCaptor.forClass(HostConfig.class);
        verify(create).withHostConfig(host.capture());
        return host.getValue();
    }

    private List<String> command() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> cmd = ArgumentCaptor.forClass(List.class);
        verify(create).withCmd(cmd.capture());
        return cmd.getValue();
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

    private void neverExits() {
        WaitContainerCmd wait = mock(WaitContainerCmd.class);
        when(waiter.waitContainerCmd(anyString())).thenReturn(wait);
        when(wait.exec(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private void logsAre(Frame... frames) {
        when(logs.exec(any(LogCollector.class))).thenAnswer(invocation -> {
            LogCollector collector = invocation.getArgument(0);
            for (Frame frame : frames) {
                collector.onNext(frame);
            }
            collector.onComplete();
            return collector;
        });
    }

    private static Frame frame(StreamType type, String text) {
        return new Frame(type, text.getBytes(StandardCharsets.UTF_8));
    }
}
