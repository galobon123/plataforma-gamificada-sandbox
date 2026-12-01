package ar.edu.utn.frc.tup.p4.agent.run;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Ulimit;
import java.util.List;
import java.util.Map;

/**
 * The create command of a container behind the layer 1 supervisor ({@code images/common/supervisor.sh}). The isolation
 * is the one of {@link RunnerSpec} without the binds, plus the ulimits of the production flags of the image
 * ({@code 04-ejecutor.md} section 4.1). The image brings its own entrypoint, so there are no arguments; the nonce, the
 * runner script and the bundle go in on stdin. The variables are the memory of the container, which the supervisor
 * exports to the runner script so it can size the heap of Node, and the time budget of the runtimes that have one
 * ({@link SupervisedJob.RuntimeKind#budgetVariable()}); nothing of the environment of the agent goes in.
 */
final class SupervisedSpec {

    /** Variable the supervisor reads to tell the runner script how much memory the container has. */
    static final String MEMORY_ENV = "SANDBOX_MEM_MB";
    /** CPU seconds the container may use before the kernel kills it (the brake of the image, clock 4). */
    static final long CPU_SECONDS = 20L;
    /**
     * CPU seconds of a Spring suite. Boot, JPA and the web layer of a small exercise were measured at 25 s of CPU, so
     * the plain Java brake would kill a healthy run; the wall clock stays bounded by the supervisor backstop.
     */
    static final long SPRING_CPU_SECONDS = 50L;
    /** Open files the container may hold. */
    static final long OPEN_FILES = 256L;
    /** SDK 10.0.401 requires this file budget; 32 MiB fails compilation in the real image tests. */
    static final long DOTNET_FILE_BYTES = 64L * 1024 * 1024;
    /** Working folder of a runtime whose build tree fits the contract's 64 MiB tmpfs. */
    static final long WORK_MB = 64L;
    /**
     * Working folder of the .NET web runtime. The portable build copies the service output (40 MiB, mostly the native SQLite
     * of every RID) twice, into the service folder and into the output of the project the hidden tests reference: a minimal
     * EF Core service leaves 95 MiB in {@code /work} after the hidden build, and 64 MiB fills the tmpfs (the build aborts
     * with exit 134 and no output). The pages are charged to the memory limit, which stays the real ceiling.
     */
    static final long DOTNET_WEB_WORK_MB = 160L;
    /** Reserve for report packaging before the supervisor's fixed 55-second backstop. */
    private static final int REPORT_MARGIN_SECONDS = 5;
    /** The .NET script must finish before the supervisor's fixed backstop. */
    static final int DOTNET_MAX_SECONDS = 50;
    /** The Spring script must finish before the supervisor's fixed backstop. */
    static final int SPRING_MAX_SECONDS = 50;

    private SupervisedSpec() {
    }

    /**
     * Builds the create command. The network is cut by the {@code none} mode of the isolation alone: flagging the
     * container as network-disabled too leaves {@code /etc/hosts} empty, and Vitest then dies at startup resolving
     * {@code localhost}.
     *
     * @param docker client that opens the command
     * @param job    what to run
     * @param name   container name
     * @param label  value of the job label
     * @return the command, ready to exec
     */
    static CreateContainerCmd build(DockerClient docker, SupervisedJob job, String name, String label) {
        long cpu = job.kind().cpuSeconds();
        HostConfig host = RunnerSpec.isolation(job.limits(), job.kind().workMb()).withUlimits(List.of(
                new Ulimit("cpu", cpu, cpu),
                new Ulimit("nofile", OPEN_FILES, OPEN_FILES),
                new Ulimit("fsize", job.kind().fileBytes(), job.kind().fileBytes())));
        return docker.createContainerCmd(job.image())
                .withName(name)
                .withUser(RunnerSpec.USER)
                .withEnv(environment(job))
                .withStdinOpen(true)
                .withStdInOnce(true)
                .withAttachStdin(true)
                .withAttachStdout(false)
                .withAttachStderr(false)
                .withTty(false)
                .withLabels(Map.of(RunnerSpec.COMPONENT_LABEL, RunnerSpec.COMPONENT, RunnerSpec.JOB_LABEL, label))
                .withHostConfig(host);
    }

    // The memory goes to every runtime; a runtime that shares one budget across its phases also gets that budget, cut
    // to leave the supervisor room to package the report before its own backstop.
    private static List<String> environment(SupervisedJob job) {
        String memory = MEMORY_ENV + "=" + job.limits().memoryMb();
        String budget = job.kind().budgetVariable();
        if (budget == null) {
            return List.of(memory);
        }
        int seconds = Math.max(1, Math.min(job.kind().maxBudgetSeconds(),
                job.limits().timeoutSec() - REPORT_MARGIN_SECONDS));
        return List.of(memory, budget + "=" + seconds);
    }
}
