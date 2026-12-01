package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Ulimit;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** The analysis container has the isolation of the JUnit runner plus a CPU-time brake. */
class AnalysisSpecTest {

    private static final Path INPUT = Path.of("/work/run-1/input").toAbsolutePath();
    private static final Path OUTPUT = Path.of("/work/run-1/output").toAbsolutePath();
    private static final RunnerLimits LIMITS = new RunnerLimits(1.5, 512, 100, 1);

    private final DockerClient docker = mock(DockerClient.class);
    private final CreateContainerCmd create = mock(CreateContainerCmd.class, RETURNS_SELF);

    private HostConfig build(AnalysisJob job) {
        when(docker.createContainerCmd(anyString())).thenReturn(create);
        AnalysisSpec.build(docker, job, "grader-x", "x");
        ArgumentCaptor<HostConfig> host = ArgumentCaptor.forClass(HostConfig.class);
        verify(create).withHostConfig(host.capture());
        return host.getValue();
    }

    private static AnalysisJob job() {
        return new AnalysisJob(new AnalysisSettings("img", LIMITS, 15, 250, "h"), INPUT, OUTPUT);
    }

    private HostConfig junitHost() {
        DockerClient other = mock(DockerClient.class);
        CreateContainerCmd cmd = mock(CreateContainerCmd.class, RETURNS_SELF);
        when(other.createContainerCmd(anyString())).thenReturn(cmd);
        RunnerSpec.build(other, new RunnerJob("img", LIMITS, INPUT, OUTPUT, "h"), "grader-x", "x");
        ArgumentCaptor<HostConfig> host = ArgumentCaptor.forClass(HostConfig.class);
        verify(cmd).withHostConfig(host.capture());
        return host.getValue();
    }

    @Test
    void theHostIsolationIsTheSameAsTheJunitRunnerExceptTheCpuBrake() {
        HostConfig analysis = build(job());
        HostConfig junit = junitHost();

        assertThat(analysis.getNetworkMode()).isEqualTo("none").isEqualTo(junit.getNetworkMode());
        assertThat(analysis.getReadonlyRootfs()).isTrue();
        assertThat(analysis.getTmpFs()).isEqualTo(junit.getTmpFs());
        assertThat(analysis.getMemory()).isEqualTo(junit.getMemory());
        assertThat(analysis.getMemorySwap()).isEqualTo(junit.getMemorySwap());
        assertThat(analysis.getMemorySwappiness()).isZero();
        assertThat(analysis.getNanoCPUs()).isEqualTo(1_500_000_000L);
        assertThat(analysis.getPidsLimit()).isEqualTo(100L);
        assertThat(analysis.getCapDrop()).isEqualTo(junit.getCapDrop());
        assertThat(analysis.getCapAdd()).isNullOrEmpty();
        assertThat(analysis.getSecurityOpts()).containsExactly("no-new-privileges:true");
        assertThat(analysis.getPrivileged()).isFalse();
        assertThat(analysis.getAutoRemove()).isFalse();
        assertThat(analysis.getInit()).isTrue();
        assertThat(analysis.getRestartPolicy()).isEqualTo(junit.getRestartPolicy());
        assertThat(analysis.getLogConfig()).isEqualTo(junit.getLogConfig());
        assertThat(junit.getUlimits()).containsExactly(new Ulimit("fsize", 33_554_432L, 33_554_432L));
    }

    @Test
    void theInputIsReadOnlyAndTheOutputReadWrite() {
        List<String> binds = new ArrayList<>();
        for (Bind bind : build(job()).getBinds()) {
            binds.add(bind.getPath() + "->" + bind.getVolume().getPath() + ":" + bind.getAccessMode());
        }

        assertThat(binds).containsExactly(INPUT + "->/input:ro", OUTPUT + "->/output:rw");
    }

    @Test
    void theCpuTimeIsCappedBySoftAndHardUlimit() {
        List<Ulimit> ulimits = List.of(build(job()).getUlimits());

        assertThat(ulimits).hasSize(1);
        assertThat(ulimits.get(0).getName()).isEqualTo("cpu");
        assertThat(ulimits.get(0).getSoft()).isEqualTo(20L);
        assertThat(ulimits.get(0).getHard()).isEqualTo(20L);
    }

    @Test
    void theImageGetsOnlyTheLimitsAsArgumentsAndNoEnvironmentNorStdin() {
        build(job());

        verify(create).withUser("1000:1000");
        verify(create).withNetworkDisabled(true);
        verify(create).withTty(false);
        verify(create).withStdinOpen(false);
        verify(create, never()).withAttachStdin(true);
        verify(create, never()).withEntrypoint(org.mockito.ArgumentMatchers.any(String[].class));
        ArgumentCaptor<List<String>> cmd = listCaptor();
        verify(create).withCmd(cmd.capture());
        assertThat(cmd.getValue()).containsExactly("--student", "/input", "--output", "/output",
                "--max-methods", "15", "--max-class-lines", "250");
        ArgumentCaptor<List<String>> env = listCaptor();
        verify(create).withEnv(env.capture());
        assertThat(env.getValue()).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static ArgumentCaptor<List<String>> listCaptor() {
        return ArgumentCaptor.forClass(List.class);
    }

    @Test
    void theLimitsAreCheckedBeforeAnythingIsSent() {
        RunnerLimits limits = LIMITS;
        for (int[] bad : new int[][] {{0, 300}, {1001, 300}, {20, 0}, {20, 100_001}, {-1, 300}}) {
            assertThatThrownBy(() -> new AnalysisSettings("img", limits, bad[0], bad[1], "h"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(new AnalysisSettings("img", limits, 1000, 100_000, "h").maxMethods()).isEqualTo(1000);
    }
}
