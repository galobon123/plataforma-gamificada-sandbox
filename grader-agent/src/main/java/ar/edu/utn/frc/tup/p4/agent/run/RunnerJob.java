package ar.edu.utn.frc.tup.p4.agent.run;

import java.nio.file.Path;
import java.util.Objects;

/**
 * What to run: the image, its limits and the host folders it is given.
 * @param image     image reference; {@code run} requires name@sha256:digest
 * @param limits    resource limits and suites timeout
 * @param inputDir  host folder with the student project, bound read-only
 * @param outputDir host folder for results.json, bound read-write
 * @param hint      short label to find the container, like a job id
 */
public record RunnerJob(String image, RunnerLimits limits, Path inputDir, Path outputDir, String hint) {

    /** All parts are required. */
    public RunnerJob {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(inputDir, "inputDir");
        Objects.requireNonNull(outputDir, "outputDir");
        Objects.requireNonNull(hint, "hint");
    }
}
