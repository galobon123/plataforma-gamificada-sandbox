package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.ListContainersCmd;
import com.github.dockerjava.api.command.RemoveContainerCmd;
import com.github.dockerjava.api.exception.ConflictException;
import com.github.dockerjava.api.exception.DockerException;
import com.github.dockerjava.api.exception.NotFoundException;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.transport.DockerHttpClient;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Startup sweep of orphan {@code grader-*} containers (Audit Item #4). */
class OrphanSweepTest {

    private static final Instant NOW = Instant.parse("2026-10-24T12:00:00Z");
    private static final long NOW_SEC = NOW.getEpochSecond();
    private static final Duration MAX_AGE = Duration.ofMinutes(30);
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final Map<String, String> COMPONENT_LABEL =
            Map.of(RunnerSpec.COMPONENT_LABEL, RunnerSpec.COMPONENT);

    private final DockerClient control = mock(DockerClient.class);
    private final ListContainersCmd listCmd = mock(ListContainersCmd.class);
    private final DockerEngine engine = new DockerEngine(control, mock(DockerClient.class), mock(DockerHttpClient.class));
    private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    private final PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    @BeforeEach
    void setUp() {
        when(control.listContainersCmd()).thenReturn(listCmd);
        when(listCmd.withShowAll(anyBoolean())).thenReturn(listCmd);
        when(listCmd.withLabelFilter(any(Map.class))).thenReturn(listCmd);
        when(listCmd.withStatusFilter(any())).thenReturn(listCmd);
    }

    // The containers are built before the stubbing of the list starts: a mock cannot be stubbed in the middle of
    // another stubbing.
    private void listReturns(Container... containers) {
        List<Container> listed = List.of(containers);
        when(listCmd.exec()).thenReturn(listed);
    }

    private RemoveContainerCmd stubRemove(String id) {
        RemoveContainerCmd cmd = mock(RemoveContainerCmd.class);
        when(cmd.withForce(anyBoolean())).thenReturn(cmd);
        when(cmd.withRemoveVolumes(anyBoolean())).thenReturn(cmd);
        when(control.removeContainerCmd(id)).thenReturn(cmd);
        return cmd;
    }

    private static Container container(String id, String[] names, String state, Map<String, String> labels,
            Long createdEpochSeconds) {
        Container c = mock(Container.class);
        when(c.getId()).thenReturn(id);
        when(c.getNames()).thenReturn(names);
        when(c.getState()).thenReturn(state);
        when(c.getLabels()).thenReturn(labels);
        when(c.getCreated()).thenReturn(createdEpochSeconds);
        return c;
    }

    private static Container grader(String id, String state, Long createdEpochSeconds) {
        return container(id, new String[]{"/grader-job-1-12345678"}, state, COMPONENT_LABEL, createdEpochSeconds);
    }

    private String stderr() {
        return errBytes.toString(StandardCharsets.UTF_8);
    }

    @Test
    void sweepsExitedAndCreatedGraderContainersAtOrBeyondMaxAgeWithoutForce() {
        Container exitedBoundary = grader("id-exited-boundary", "exited", NOW_SEC - 1800L);
        Container createdOlder = container("id-created-older",
                new String[]{"grader-job-2-87654321"}, "CREATED", COMPONENT_LABEL, NOW_SEC - 3600L);
        RemoveContainerCmd rmExited = stubRemove("id-exited-boundary");
        RemoveContainerCmd rmCreated = stubRemove("id-created-older");
        when(listCmd.exec()).thenReturn(List.of(exitedBoundary, createdOlder));

        RunnerContainer.sweepOrphans(engine, MAX_AGE, CLOCK, err);

        verify(listCmd).withShowAll(true);
        verify(listCmd).withLabelFilter(COMPONENT_LABEL);
        verify(listCmd).withStatusFilter(List.of("exited", "created"));
        verify(rmExited).withForce(false);
        verify(rmExited).withRemoveVolumes(true);
        verify(rmExited).exec();
        verify(rmCreated).withForce(false);
        verify(rmCreated).withRemoveVolumes(true);
        verify(rmCreated).exec();
        assertThat(stderr()).isEmpty();
    }

    @Test
    void neverTouchesRunningPausedRestartingRemovingDeadOrNullStateContainers() {
        long old = NOW_SEC - 7200L;
        listReturns(
                grader("c-running", "running", old),
                grader("c-running-upper", "RUNNING", old),
                grader("c-paused", "paused", old),
                grader("c-restarting", "restarting", old),
                grader("c-removing", "removing", old),
                grader("c-dead", "dead", old),
                grader("c-null-state", null, old));

        OrphanSweep.sweepContainers(engine, MAX_AGE, CLOCK, err);

        verify(control, never()).removeContainerCmd(any());
        assertThat(stderr()).isEmpty();
    }

    @Test
    void neverTouchesContainersYoungerThanMaxAgeOrWithInvalidCreatedTimestamp() {
        listReturns(
                grader("c-just-under", "exited", NOW_SEC - 1799L),
                grader("c-fresh", "created", NOW_SEC - 10L),
                grader("c-zero-created", "exited", 0L),
                grader("c-neg-created", "exited", -500L),
                grader("c-null-created", "exited", null));

        OrphanSweep.sweepContainers(engine, MAX_AGE, CLOCK, err);

        verify(control, never()).removeContainerCmd(any());
        assertThat(stderr()).isEmpty();
    }

    @Test
    void neverTouchesContainersWithMissingOrForeignLabelOrNonGraderName() {
        long old = NOW_SEC - 3600L;
        listReturns(
                container("c-no-labels", new String[]{"/grader-job-1-aaaaaaaa"}, "exited", null, old),
                container("c-empty-labels", new String[]{"/grader-job-2-bbbbbbbb"}, "exited", Map.of(), old),
                container("c-wrong-label", new String[]{"/grader-job-3-cccccccc"}, "exited",
                        Map.of(RunnerSpec.COMPONENT_LABEL, "other-service"), old),
                container("c-wrong-name", new String[]{"/postgres-db"}, "exited", COMPONENT_LABEL, old),
                container("c-empty-names", new String[0], "exited", COMPONENT_LABEL, old),
                container("c-null-names", null, "exited", COMPONENT_LABEL, old),
                container(null, new String[]{"/grader-job-4-dddddddd"}, "exited", COMPONENT_LABEL, old),
                container("   ", new String[]{"/grader-job-5-eeeeeeee"}, "exited", COMPONENT_LABEL, old));

        OrphanSweep.sweepContainers(engine, MAX_AGE, CLOCK, err);

        verify(control, never()).removeContainerCmd(any());
        assertThat(stderr()).isEmpty();
    }

    @Test
    void daemonListFailureLogsSingleSanitizedWarningAndDoesNotAbort() {
        when(listCmd.exec()).thenThrow(
                new DockerException("GET /v1.44/containers/json forbidden on /var/run/docker.sock", 403));

        OrphanSweep.sweepContainers(engine, MAX_AGE, CLOCK, err);

        verify(control, never()).removeContainerCmd(any());
        assertThat(stderr())
                .hasLineCount(1)
                .startsWith("grader-agent: warning: could not list orphan containers (DockerException)")
                .doesNotContain("/var/run/docker.sock", "forbidden");
    }

    @Test
    void singleContainerRemoveFailureOrNotFoundContinuesSweepingRemainingContainers() {
        long old = NOW_SEC - 3600L;
        RemoveContainerCmd rm1 = stubRemove("id-gone");
        doThrow(new NotFoundException("already removed")).when(rm1).exec();
        RemoveContainerCmd rm2 = stubRemove("id-conflict");
        doThrow(new ConflictException("container started on /var/lib/docker")).when(rm2).exec();
        RemoveContainerCmd rm3 = stubRemove("id-ok");
        listReturns(
                grader("id-gone", "exited", old),
                grader("id-conflict", "created", old),
                grader("id-ok", "exited", old));

        OrphanSweep.sweepContainers(engine, MAX_AGE, CLOCK, err);

        verify(rm1).exec();
        verify(rm2).exec();
        verify(rm3).exec();
        assertThat(stderr())
                .hasLineCount(1)
                .startsWith("grader-agent: warning: could not remove orphan container id-conflict (ConflictException)")
                .doesNotContain("/var/lib/docker");
    }

    @Test
    void rejectsNonPositiveMaxAge() {
        assertThatThrownBy(() -> OrphanSweep.sweepContainers(engine, Duration.ZERO, CLOCK, err))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> OrphanSweep.sweepContainers(engine, Duration.ofMinutes(-5), CLOCK, err))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
