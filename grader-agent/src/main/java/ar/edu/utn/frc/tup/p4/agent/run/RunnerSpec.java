package ar.edu.utn.frc.tup.p4.agent.run;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.model.AccessMode;
import com.github.dockerjava.api.model.Bind;
import com.github.dockerjava.api.model.Capability;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.LogConfig;
import com.github.dockerjava.api.model.RestartPolicy;
import com.github.dockerjava.api.model.Ulimit;
import com.github.dockerjava.api.model.Volume;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The create command of the runner container (contract section 2). Nothing
 * of the agent's environment goes in: the env list is explicitly empty, so
 * the OIDC request variables of the workflow never reach student code.
 */
final class RunnerSpec {

    /** Label that marks the containers of this agent. */
    static final String COMPONENT_LABEL = "sandbox.component";
    /** Value of {@link #COMPONENT_LABEL}. */
    static final String COMPONENT = "grader-agent";
    /** Label with the job hint. */
    static final String JOB_LABEL = "sandbox.job";
    /** Classpath of the runner: the JUnit console and the runner libraries. */
    static final String LIBS = "/libs/junit-platform-console-standalone-1.10.2.jar:/opt/runner/lib/*";

    /** Where the student project is mounted. */
    static final String INPUT = "/input";
    /** Where results.json is written. */
    static final String OUTPUT = "/output";
    /** Working folder, a tmpfs. */
    private static final String WORK = "/work";
    /** Size of the working folder of the JUnit runner, in MiB; each supervised runtime declares its own. */
    static final long WORK_MB = 64L;
    /** Mount options of the working folder, as in the contract; the size goes in the placeholder. */
    private static final String WORK_TMPFS = "rw,noexec,nosuid,nodev,size=%dm,mode=0700,uid=1000,gid=1000";
    /** User of the runner image. */
    static final String USER = "1000:1000";
    /** Bytes per MiB. */
    private static final long BYTES_PER_MB = 1_048_576L;
    /** Memory kept out of the suite heap: the runner JVM and the native memory of the suite JVM (an estimate, see 03-aislamiento). */
    static final long RUNNER_RESERVE_MB = 160L;
    /**
     * Environment variable the runner reads for the heap of the suite JVM. Under 64 MB of heap (memory of 223 MB or
     * less) a suite is unrealistic.
     */
    static final String SUITE_HEAP_ENV = "SUITE_HEAP_MB";
    /** Smallest heap the runner accepts for a suite JVM. */
    static final long MIN_SUITE_HEAP_MB = 16L;
    /** Nano CPUs per CPU. */
    private static final double NANOS_PER_CPU = 1_000_000_000d;
    /** Daemon log driver cap, so noisy student output cannot fill the disk. */
    private static final String LOG_MAX_SIZE = "8m";
    /** Maximum file size in bytes (32 MiB, as specified in 04-ejecutor.md §4.1). */
    static final long FSIZE_LIMIT_BYTES = 33_554_432L;

    private RunnerSpec() {
    }

    /**
     * Builds the create command.
     * @param docker client that opens the command
     * @param job    what to run
     * @param name   container name
     * @param label  value of the job label
     * @return the command, ready to exec
     */
    static CreateContainerCmd build(DockerClient docker, RunnerJob job, String name, String label) {
        RunnerLimits limits = job.limits();
        HostConfig host = hostConfig(limits, job.inputDir(), job.outputDir());
        return docker.createContainerCmd(job.image())
                .withName(name)
                .withUser(USER)
                .withCmd(arguments(limits))
                .withEnv(environment(limits))
                .withStdinOpen(true)
                .withStdInOnce(true)
                .withAttachStdin(true)
                .withAttachStdout(false)
                .withAttachStderr(false)
                .withTty(false)
                .withNetworkDisabled(true)
                .withLabels(Map.of(COMPONENT_LABEL, COMPONENT, JOB_LABEL, label))
                .withHostConfig(host);
    }

    /**
     * The isolation shared by every container of this agent: no network, read-only root, tmpfs work folder, the
     * profile's memory, CPUs and pids, no capabilities, and the two binds.
     *
     * @param limits    resource limits
     * @param inputDir  host folder bound read-only on /input
     * @param outputDir host folder bound read-write on /output
     * @return the host configuration
     */
    static HostConfig hostConfig(RunnerLimits limits, Path inputDir, Path outputDir) {
        return isolation(limits, WORK_MB)
                .withBinds(bind(inputDir, INPUT, AccessMode.ro),
                        bind(outputDir, OUTPUT, AccessMode.rw));
    }

    /**
     * The isolation without the binds: no network, read-only root, tmpfs work folder, the memory, CPUs and pids of
     * the profile, and no capabilities. A container that takes its input on stdin, like the ones behind the layer 1
     * supervisor, needs no more. The pages of the tmpfs are charged to the memory cgroup, so the memory limit stays the
     * real ceiling; the size only caps how much of it the working folder can take.
     *
     * @param limits resource limits
     * @param workMb size of the tmpfs working folder, in MiB
     * @return the host configuration, without binds
     */
    static HostConfig isolation(RunnerLimits limits, long workMb) {
        long memoryBytes = limits.memoryMb() * BYTES_PER_MB;
        return HostConfig.newHostConfig()
                .withNetworkMode("none")
                .withReadonlyRootfs(true)
                .withTmpFs(Map.of(WORK, WORK_TMPFS.formatted(workMb)))
                .withMemory(memoryBytes)
                .withMemorySwap(memoryBytes)
                .withMemorySwappiness(0L)
                .withNanoCPUs(Math.round(limits.cpus() * NANOS_PER_CPU))
                .withPidsLimit(limits.pids())
                .withCapDrop(Capability.ALL)
                .withSecurityOpts(List.of("no-new-privileges:true"))
                .withPrivileged(false)
                .withAutoRemove(false)
                .withInit(true)
                .withRestartPolicy(RestartPolicy.noRestart())
                .withUlimits(List.of(new Ulimit("fsize", FSIZE_LIMIT_BYTES, FSIZE_LIMIT_BYTES)))
                .withLogConfig(new LogConfig(LogConfig.LoggingType.JSON_FILE, logOptions()));
    }

    /**
     * The arguments after the image's entrypoint.
     *
     * @param limits resource limits
     * @return the runner command line
     */
    static List<String> arguments(RunnerLimits limits) {
        return List.of(
                "--student", INPUT,
                "--suites", INPUT + "/" + SourceArchive.SUITES_FILE,
                "--output", OUTPUT,
                "--output-base", OUTPUT,
                "--work", WORK,
                "--libs", LIBS,
                "--total-timeout-seconds", Integer.toString(limits.timeoutSec()),
                "--expect-memory-mb", Long.toString(limits.memoryMb()),
                "--expect-pids", Long.toString(limits.pids()),
                "--expect-cpus", BigDecimal.valueOf(limits.cpus()).stripTrailingZeros().toPlainString());
    }

    /**
     * The environment of the container: only the heap of the suite JVM. It goes in the environment and not in the
     * command line so that a runner image pinned before this existed (it rejects unknown flags) ignores it and keeps its
     * fixed heap. Nothing of the agent's own environment goes in.
     *
     * @param limits resource limits
     * @return the {@code NAME=value} entries
     */
    static List<String> environment(RunnerLimits limits) {
        return List.of(SUITE_HEAP_ENV + "=" + suiteHeapMb(limits.memoryMb()));
    }

    /**
     * The heap of the JVM that runs each suite: the container memory minus what the rest needs (the runner JVM, now
     * capped by the image, plus the metaspace, code and thread stacks of the suite JVM). It never goes below
     * {@link #MIN_SUITE_HEAP_MB}, the smallest value the runner accepts.
     *
     * @param memoryMb memory limit of the container, in MiB
     * @return the {@code -Xmx} budget of the suite JVM, in MiB
     */
    static long suiteHeapMb(long memoryMb) {
        return Math.max(MIN_SUITE_HEAP_MB, memoryMb - RUNNER_RESERVE_MB);
    }

    private static Bind bind(Path hostDir, String target, AccessMode mode) {
        return new Bind(hostDir.toAbsolutePath().normalize().toString(), new Volume(target), mode);
    }

    private static Map<String, String> logOptions() {
        Map<String, String> options = new LinkedHashMap<>();
        options.put("max-size", LOG_MAX_SIZE);
        options.put("max-file", "1");
        return options;
    }
}
