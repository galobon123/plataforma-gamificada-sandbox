package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Ulimit;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** A container behind the supervisor has the isolation of the JUnit runner, no binds and the brakes of its image. */
class SupervisedSpecTest {

    private static final RunnerLimits LIMITS = new RunnerLimits(2, 512, 128, 60);

    private final DockerClient docker = mock(DockerClient.class);
    private final CreateContainerCmd create = mock(CreateContainerCmd.class, RETURNS_SELF);

    private HostConfig build() {
        when(docker.createContainerCmd(anyString())).thenReturn(create);
        SupervisedSpec.build(docker, new SupervisedJob("img@sha256:" + "a".repeat(64), LIMITS, "h"), "grader-x", "x");
        ArgumentCaptor<HostConfig> host = ArgumentCaptor.forClass(HostConfig.class);
        verify(create).withHostConfig(host.capture());
        return host.getValue();
    }

    @Test
    void isolatesTheContainerLikeTheJunitRunner() {
        HostConfig host = build();

        assertThat(host.getNetworkMode()).isEqualTo("none");
        assertThat(host.getReadonlyRootfs()).isTrue();
        assertThat(host.getTmpFs()).containsKey("/work");
        assertThat(host.getMemory()).isEqualTo(512L * 1024 * 1024);
        assertThat(host.getMemorySwap()).isEqualTo(host.getMemory());
        assertThat(host.getNanoCPUs()).isEqualTo(2_000_000_000L);
        assertThat(host.getPidsLimit()).isEqualTo(128L);
        assertThat(host.getPrivileged()).isFalse();
        assertThat(host.getBinds()).isNullOrEmpty();
    }

    @Test
    void appliesTheUlimitsOfTheProductionFlagsOfTheImage() {
        List<Ulimit> ulimits = List.of(build().getUlimits());

        assertThat(ulimits).extracting(Ulimit::getName).containsExactlyInAnyOrder("cpu", "nofile", "fsize");
        assertThat(ulimits).filteredOn(limit -> "cpu".equals(limit.getName()))
                .extracting(Ulimit::getSoft).containsExactly((int) SupervisedSpec.CPU_SECONDS);
        assertThat(ulimits).filteredOn(limit -> "fsize".equals(limit.getName()))
                .extracting(Ulimit::getSoft).containsExactly(32 * 1024 * 1024);
    }

    @Test
    void keepsTheEntrypointOfTheImageAndPassesOnlyTheMemory() {
        build();

        verify(create).withEnv(List.of("SANDBOX_MEM_MB=512"));
        verify(create, never()).withCmd(anyList());
        verify(create).withUser("1000:1000");
        verify(create).withStdinOpen(true);
        // Flagging it network-disabled empties /etc/hosts and Vitest cannot resolve localhost; the mode none is enough.
        verify(create, never()).withNetworkDisabled(anyBoolean());
    }

    @Test
    void dotnetWebGetsTheLargerWorkingFolderItsDoubleBuildNeeds() {
        when(docker.createContainerCmd(anyString())).thenReturn(create);
        SupervisedSpec.build(docker, new SupervisedJob("image", LIMITS, "h",
                SupervisedJob.RuntimeKind.DOTNET_WEB), "grader-x", "x");
        ArgumentCaptor<HostConfig> host = ArgumentCaptor.forClass(HostConfig.class);
        verify(create).withHostConfig(host.capture());
        // 64 MiB filled up during the hidden build of a minimal EF Core service (95 MiB measured), aborting with 134.
        assertThat(host.getValue().getTmpFs())
                .containsEntry("/work", "rw,noexec,nosuid,nodev,size=160m,mode=0700,uid=1000,gid=1000");
        assertThat(host.getValue().getMemory()).isEqualTo(512L * 1024 * 1024);
    }

    @Test
    void dotnetBudgetsItsJitBackingFileWithoutChangingTheOtherLimits() {
        when(docker.createContainerCmd(anyString())).thenReturn(create);
        SupervisedSpec.build(docker, new SupervisedJob("image", LIMITS, "h",
                SupervisedJob.RuntimeKind.DOTNET), "grader-x", "x");
        ArgumentCaptor<HostConfig> host = ArgumentCaptor.forClass(HostConfig.class);
        verify(create).withHostConfig(host.capture());
        assertThat(List.of(host.getValue().getUlimits())).filteredOn(limit -> "fsize".equals(limit.getName()))
                .extracting(Ulimit::getSoft).containsExactly(64 * 1024 * 1024);
        assertThat(List.of(host.getValue().getUlimits())).filteredOn(limit -> "nofile".equals(limit.getName()))
                .extracting(Ulimit::getSoft).containsExactly(256);
        assertThat(host.getValue().getReadonlyRootfs()).isTrue();
        assertThat(host.getValue().getTmpFs()).containsValue("rw,noexec,nosuid,nodev,size=64m,mode=0700,uid=1000,gid=1000");
        assertThat(host.getValue().getNetworkMode()).isEqualTo("none");
    }

    @Test
    void anEphemeralDatabaseHasNoVolumeNoBindAndOnlyTheTmpfsToWrite() {
        when(docker.createContainerCmd(anyString())).thenReturn(create);
        SupervisedSpec.build(docker, new SupervisedJob("image", LIMITS, "h",
                SupervisedJob.RuntimeKind.DOTNET), "grader-x", "x");
        ArgumentCaptor<HostConfig> host = ArgumentCaptor.forClass(HostConfig.class);
        verify(create).withHostConfig(host.capture());

        assertThat(host.getValue().getBinds()).isNullOrEmpty();
        assertThat(host.getValue().getVolumesFrom()).isNullOrEmpty();
        assertThat(host.getValue().getMounts()).isNullOrEmpty();
        assertThat(host.getValue().getTmpFs()).containsOnlyKeys("/work");
        verify(create, never()).withVolumes(anyList());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"30,25", "60,50", "120,50", "1,1"})
    void dotnetSharesTheProfileBudgetAcrossAllPhases(int configured, int budget) {
        when(docker.createContainerCmd(anyString())).thenReturn(create);
        SupervisedSpec.build(docker, new SupervisedJob("image", new RunnerLimits(1, 512, 128, configured), "h",
                SupervisedJob.RuntimeKind.DOTNET), "grader-x", "x");
        verify(create).withEnv(List.of("SANDBOX_MEM_MB=512", "SANDBOX_DOTNET_SECONDS=" + budget));
    }

}
