package ar.edu.utn.frc.tup.p4.agent.run;

import com.github.dockerjava.api.DockerClient;
import com.github.dockerjava.api.command.CreateContainerCmd;
import com.github.dockerjava.api.model.HostConfig;
import com.github.dockerjava.api.model.Ulimit;
import java.util.List;
import java.util.Map;

/**
 * The create command of the PMD analysis container. The isolation is the one of {@link RunnerSpec}; the differences are
 * the arguments (the image's analysis entrypoint with the two limits), no stdin, an empty environment, and a CPU-time
 * brake the JUnit runner does not have.
 */
final class AnalysisSpec {

    /** CPU seconds the analysis may use before the kernel kills it (the wall-clock budget of the image is the same). */
    static final long CPU_SECONDS = 20L;

    private AnalysisSpec() {
    }

    /**
     * Builds the create command.
     *
     * @param docker client that opens the command
     * @param job    what to run
     * @param name   container name
     * @param label  value of the job label
     * @return the command, ready to exec
     */
    static CreateContainerCmd build(DockerClient docker, AnalysisJob job, String name, String label) {
        AnalysisSettings settings = job.settings();
        HostConfig host = RunnerSpec.hostConfig(settings.limits(), job.inputDir(), job.outputDir())
                .withUlimits(List.of(new Ulimit("cpu", CPU_SECONDS, CPU_SECONDS)));
        return docker.createContainerCmd(settings.image())
                .withName(name)
                .withUser(RunnerSpec.USER)
                .withCmd(arguments(settings))
                .withEnv(List.of())
                .withStdinOpen(false)
                .withAttachStdout(false)
                .withAttachStderr(false)
                .withTty(false)
                .withNetworkDisabled(true)
                .withLabels(Map.of(RunnerSpec.COMPONENT_LABEL, RunnerSpec.COMPONENT, RunnerSpec.JOB_LABEL, label))
                .withHostConfig(host);
    }

    /**
     * The arguments after the image's entrypoint. The limits are integers validated by {@link AnalysisSettings}.
     *
     * @param settings what the job asks for
     * @return the command line of {@code analyze.sh}
     */
    static List<String> arguments(AnalysisSettings settings) {
        return List.of(
                "--student", RunnerSpec.INPUT,
                "--output", RunnerSpec.OUTPUT,
                "--max-methods", Integer.toString(settings.maxMethods()),
                "--max-class-lines", Integer.toString(settings.maxClassLines()));
    }
}
