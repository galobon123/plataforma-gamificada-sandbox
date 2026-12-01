package ar.edu.utn.frc.tup.p4.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.p4.agent.config.WorkDirectory;
import ar.edu.utn.frc.tup.p4.agent.run.DockerEngine;
import ar.edu.utn.frc.tup.p4.agent.run.RunException;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerJob;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerLimits;
import ar.edu.utn.frc.tup.p4.agent.run.SupervisedJob;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.ListContainersCmd;
import com.github.dockerjava.api.command.RemoveContainerCmd;
import com.github.dockerjava.api.model.Container;
import com.github.dockerjava.transport.DockerHttpClient;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The entry point reports each failure in one line and exits non-zero. */
class AgentMainTest {

    private static final String SECRET = "super-secret-request-token";
    private static final String JOB_TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJqb2IiOiJqb2ItMSJ9.c2lnbmF0dXJl";
    private static final Instant NOW = Instant.parse("2026-10-24T12:00:00Z");

    @TempDir
    private Path temp;

    private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    private final PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    private static Map<String, String> fullEnv() {
        Map<String, String> env = new HashMap<>();
        env.put("GRADER_JOB_ID", "job-1");
        env.put("GRADER_API_BASE_URL", "https://gw.example.org/api/sandbox/public");
        env.put("ACTIONS_ID_TOKEN_REQUEST_URL", "https://actions.example.org/token?api-version=2.0");
        env.put("ACTIONS_ID_TOKEN_REQUEST_TOKEN", SECRET);
        return env;
    }

    private String stderr() {
        return errBytes.toString(StandardCharsets.UTF_8);
    }

    @Test
    void theStartupLineNamesTheBuildCommitTheImageCarries() {
        String commit = "5175ce04c0ffee5175ce04c0ffee5175ce04c0ff";

        assertThat(AgentMain.buildLine(name -> AgentMain.BUILD_COMMIT_VARIABLE.equals(name) ? commit : null))
                .isEqualTo("grader-agent: build commit " + commit);
    }

    @Test
    void anImageBuiltWithoutACommitOrWithANonHexValueSaysUnknown() {
        assertThat(AgentMain.buildLine(name -> null)).isEqualTo("grader-agent: build commit unknown");
        assertThat(AgentMain.buildLine(name -> "unknown")).isEqualTo("grader-agent: build commit unknown");
        assertThat(AgentMain.buildLine(name -> "abc\nINJECTED")).isEqualTo("grader-agent: build commit unknown");
    }

    @Test
    void aFlowThatEndsCleanlyExitsOkAndPrintsNothing() {
        assertThat(AgentMain.execute(() -> { }, err)).isEqualTo(AgentMain.EXIT_OK);
        assertThat(stderr()).isEmpty();
    }

    @Test
    void aManifestFailureExitsWithItsOwnCodeAndOneLine() {
        int code = AgentMain.execute(() -> {
            throw new GradingFlowException(GradingFlowException.Stage.MANIFEST, "no manifest", null);
        }, err);

        assertThat(code).isEqualTo(AgentMain.EXIT_MANIFEST_ERROR);
        assertThat(stderr()).isEqualTo("grader-agent: no manifest" + System.lineSeparator());
    }

    @Test
    void aFailureAfterTheManifestExitsWithItsOwnCode() {
        int code = AgentMain.execute(() -> {
            throw new GradingFlowException(GradingFlowException.Stage.AFTER_MANIFEST, "not graded", null);
        }, err);

        assertThat(code).isEqualTo(AgentMain.EXIT_FLOW_ERROR);
        assertThat(stderr()).contains("not graded").hasLineCount(1);
    }

    @Test
    void aMessageWithLineBreaksStaysOnOneLine() {
        AgentMain.execute(() -> {
            throw new GradingFlowException(GradingFlowException.Stage.AFTER_MANIFEST, "bad\nname\r\nhere", null);
        }, err);

        assertThat(stderr()).hasLineCount(1).contains("bad?name??here");
    }

    @Test
    void anEngineThatCannotBeClosedIsReportedInOneLineAndNotThrown() throws Exception {
        DockerClient control = mock(DockerClient.class);
        doThrow(new IOException("socket said: student-name\nnext line")).when(control).close();
        DockerEngine engine = new DockerEngine(control, mock(DockerClient.class), mock(DockerHttpClient.class));

        AgentMain.release(engine, err);

        assertThat(stderr()).hasLineCount(1).startsWith("grader-agent: warning: could not close the docker clients")
                .contains("IOException").doesNotContain("student-name");
    }

    @Test
    void anEngineThatClosesCleanlyReportsNothing() {
        AgentMain.release(new DockerEngine(mock(DockerClient.class), mock(DockerClient.class),
                mock(DockerHttpClient.class)), err);

        assertThat(stderr()).isEmpty();
    }

    @Test
    void theExitCodesAreDistinct() {
        assertThat(Set.of(AgentMain.EXIT_OK, AgentMain.EXIT_CONFIG_ERROR, AgentMain.EXIT_MANIFEST_ERROR,
                AgentMain.EXIT_FLOW_ERROR)).hasSize(4);
    }

    @Test
    void aMissingJobIdExitsWithTheConfigErrorAndOneLine() {
        Map<String, String> env = fullEnv();
        env.remove("GRADER_JOB_ID");

        assertThat(AgentMain.run(env::get, err)).isEqualTo(AgentMain.EXIT_CONFIG_ERROR);
        assertThat(stderr()).contains("GRADER_JOB_ID").hasLineCount(1);
    }

    @Test
    void aMissingBaseUrlIsReported() {
        Map<String, String> env = fullEnv();
        env.remove("GRADER_API_BASE_URL");

        assertThat(AgentMain.run(env::get, err)).isEqualTo(AgentMain.EXIT_CONFIG_ERROR);
        assertThat(stderr()).contains("GRADER_API_BASE_URL");
    }

    @Test
    void aMissingWorkDirectoryIsAConfigErrorBeforeAnythingIsAsked() {
        assertThat(AgentMain.run(fullEnv()::get, err)).isEqualTo(AgentMain.EXIT_CONFIG_ERROR);
        assertThat(stderr()).contains("GRADER_WORK_DIR").hasLineCount(1);
    }

    @Test
    void aJobWithoutIdTokenPermissionIsReportedWithoutLeakingTheOtherSecret() {
        Map<String, String> env = fullEnv();
        env.remove("ACTIONS_ID_TOKEN_REQUEST_URL");

        assertThat(AgentMain.run(env::get, err)).isEqualTo(AgentMain.EXIT_CONFIG_ERROR);
        assertThat(stderr()).contains("ACTIONS_ID_TOKEN_REQUEST_URL").doesNotContain(SECRET);
    }

    @Test
    void aMissingRequestTokenIsReported() {
        Map<String, String> env = fullEnv();
        env.remove("ACTIONS_ID_TOKEN_REQUEST_TOKEN");

        assertThat(AgentMain.run(env::get, err)).isEqualTo(AgentMain.EXIT_CONFIG_ERROR);
        assertThat(stderr()).contains("ACTIONS_ID_TOKEN_REQUEST_TOKEN");
    }

    @Test
    void aRequestTokenWithALineBreakIsAConfigErrorNotACrash() {
        Map<String, String> env = fullEnv();
        env.put("ACTIONS_ID_TOKEN_REQUEST_TOKEN", SECRET + "\r\nX-Injected: 1");

        assertThat(AgentMain.run(env::get, err)).isEqualTo(AgentMain.EXIT_CONFIG_ERROR);
        assertThat(stderr()).contains("ACTIONS_ID_TOKEN_REQUEST_TOKEN").doesNotContain(SECRET);
    }

    @Test
    void aJobTokenWithoutActionsVariablesGetsPastTheCredentials() {
        Map<String, String> env = fullEnv();
        env.remove("ACTIONS_ID_TOKEN_REQUEST_URL");
        env.remove("ACTIONS_ID_TOKEN_REQUEST_TOKEN");
        env.put("GRADER_JOB_TOKEN", JOB_TOKEN);

        // The next missing piece is the work directory, so the credentials were accepted.
        assertThat(AgentMain.run(env::get, err)).isEqualTo(AgentMain.EXIT_CONFIG_ERROR);
        assertThat(stderr()).contains("GRADER_WORK_DIR").hasLineCount(1).doesNotContain(JOB_TOKEN);
    }

    @Test
    void aJobTokenTogetherWithActionsVariablesExitsWithTheConfigErrorAndNoSecret() {
        Map<String, String> env = fullEnv();
        env.put("GRADER_JOB_TOKEN", JOB_TOKEN);

        assertThat(AgentMain.run(env::get, err)).isEqualTo(AgentMain.EXIT_CONFIG_ERROR);
        assertThat(stderr()).contains("mutually exclusive").hasLineCount(1).doesNotContain(JOB_TOKEN, SECRET);
    }

    @Test
    void anInvalidJobTokenIsAConfigErrorThatDoesNotEchoIt() {
        Map<String, String> env = fullEnv();
        env.remove("ACTIONS_ID_TOKEN_REQUEST_URL");
        env.remove("ACTIONS_ID_TOKEN_REQUEST_TOKEN");
        env.put("GRADER_JOB_TOKEN", "CANARY-secret.aaa.b+b");

        assertThat(AgentMain.run(env::get, err)).isEqualTo(AgentMain.EXIT_CONFIG_ERROR);
        assertThat(stderr()).contains("GRADER_JOB_TOKEN is not a JWT").doesNotContain("CANARY-secret");
    }

    @Test
    void anInvalidOrphanContainerMaxAgeExitsWithConfigError() {
        Map<String, String> env = fullEnv();
        env.put(WorkDirectory.VARIABLE, temp.toString());
        env.put(WorkDirectory.ORPHAN_CONTAINER_MAX_AGE_MINUTES_VARIABLE, "0");

        assertThat(AgentMain.run(env::get, err)).isEqualTo(AgentMain.EXIT_CONFIG_ERROR);
        assertThat(stderr()).contains(WorkDirectory.ORPHAN_CONTAINER_MAX_AGE_MINUTES_VARIABLE).hasLineCount(1);
    }

    @Test
    void anInvalidOrphanRunMaxAgeExitsWithConfigError() {
        Map<String, String> env = fullEnv();
        env.put(WorkDirectory.VARIABLE, temp.toString());
        env.put(WorkDirectory.ORPHAN_RUN_MAX_AGE_MINUTES_VARIABLE, "-10");

        assertThat(AgentMain.run(env::get, err)).isEqualTo(AgentMain.EXIT_CONFIG_ERROR);
        assertThat(stderr()).contains(WorkDirectory.ORPHAN_RUN_MAX_AGE_MINUTES_VARIABLE).hasLineCount(1);
    }

    @Test
    void sweepOrphansRemovesOldRunFoldersAndOldStoppedContainersAndClosesEngine() throws Exception {
        Path oldRun = Files.createDirectory(temp.resolve("run-stale"));
        Files.setLastModifiedTime(oldRun, FileTime.from(NOW.minus(Duration.ofHours(2))));

        DockerClient control = mock(DockerClient.class);
        ListContainersCmd listCmd = mock(ListContainersCmd.class);
        when(control.listContainersCmd()).thenReturn(listCmd);
        when(listCmd.withShowAll(anyBoolean())).thenReturn(listCmd);
        when(listCmd.withLabelFilter(any(Map.class))).thenReturn(listCmd);
        when(listCmd.withStatusFilter(any())).thenReturn(listCmd);

        Container stale = mock(Container.class);
        when(stale.getId()).thenReturn("c-stale");
        when(stale.getNames()).thenReturn(new String[]{"/grader-job-1-12345678"});
        when(stale.getState()).thenReturn("exited");
        when(stale.getLabels()).thenReturn(Map.of("sandbox.component", "grader-agent"));
        when(stale.getCreated()).thenReturn(NOW.minus(Duration.ofMinutes(45)).getEpochSecond());
        when(listCmd.exec()).thenReturn(List.of(stale));

        RemoveContainerCmd removeCmd = mock(RemoveContainerCmd.class);
        when(removeCmd.withForce(anyBoolean())).thenReturn(removeCmd);
        when(removeCmd.withRemoveVolumes(anyBoolean())).thenReturn(removeCmd);
        when(control.removeContainerCmd("c-stale")).thenReturn(removeCmd);

        DockerEngine engine = new DockerEngine(control, mock(DockerClient.class), mock(DockerHttpClient.class));
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

        AgentMain.sweepOrphans(temp, Duration.ofMinutes(30), Duration.ofMinutes(60), () -> engine, clock, err);

        assertThat(oldRun).doesNotExist();
        verify(removeCmd).exec();
        verify(control).close();
        assertThat(stderr()).isEmpty();
    }

    @Test
    void sweepOrphansStillSweepsRunFoldersAndLogsWarningWhenDockerConnectionFails() throws Exception {
        Path oldRun = Files.createDirectory(temp.resolve("run-stale"));
        Files.setLastModifiedTime(oldRun, FileTime.from(NOW.minus(Duration.ofHours(2))));
        Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

        AgentMain.sweepOrphans(temp, Duration.ofMinutes(30), Duration.ofMinutes(60), () -> {
            throw new RunException("cannot reach /var/run/docker.sock");
        }, clock, err);

        assertThat(oldRun).doesNotExist();
        assertThat(stderr())
                .hasLineCount(1)
                .startsWith("grader-agent: warning: could not sweep orphan containers (RunException)")
                .doesNotContain("/var/run/docker.sock");
    }

    @Test
    void theRunnerOfTheFlowReachesTheSupervisedPathAndReleasesTheEngine() throws Exception {
        DockerClient control = mock(DockerClient.class);
        DockerEngine engine = new DockerEngine(control, mock(DockerClient.class), mock(DockerHttpClient.class));
        SupervisedJob job = new SupervisedJob("img", new RunnerLimits(1, 64, 10, 5), "vitest");

        assertThatThrownBy(() -> AgentMain.onDaemon(() -> engine, err).runSupervised(job, new byte[0]))
                .isInstanceOf(RunException.class)
                .hasMessage("runner image is not pinned by digest");
        verify(control).close();
    }

    @Test
    void theRunnerOfTheFlowStillRunsPlainJobsAndReleasesTheEngine() throws Exception {
        DockerClient control = mock(DockerClient.class);
        DockerEngine engine = new DockerEngine(control, mock(DockerClient.class), mock(DockerHttpClient.class));
        RunnerJob job = new RunnerJob("img", new RunnerLimits(1, 64, 10, 5), temp, temp, "junit");

        assertThatThrownBy(() -> AgentMain.onDaemon(() -> engine, err).run(job, new byte[0]))
                .isInstanceOf(RunException.class)
                .hasMessage("runner image is not pinned by digest");
        verify(control).close();
    }
}
