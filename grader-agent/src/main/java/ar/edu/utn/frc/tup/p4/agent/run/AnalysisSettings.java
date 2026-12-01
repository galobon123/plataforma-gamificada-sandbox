package ar.edu.utn.frc.tup.p4.agent.run;

import java.util.Objects;

/**
 * What an analysis job asks for, apart from the folders: the image, the container limits and the two numeric limits of
 * the tool. The numbers are checked with the same bounds the image enforces, so a bad request fails before a container.
 *
 * @param image        image reference; {@code runAnalysis} requires name@sha256:digest
 * @param limits       resource limits; {@code timeoutSec} is the time the tool may take
 * @param maxMethods   most methods a class may have, 1 to 1000
 * @param maxClassLines most lines a class body may have, 1 to 100000
 * @param hint         short label to find the container, like a job id
 */
public record AnalysisSettings(String image, RunnerLimits limits, int maxMethods, int maxClassLines, String hint) {

    /** Largest method limit the image accepts. */
    static final int MAX_METHODS_CEILING = 1000;
    /** Largest class-length limit the image accepts. */
    static final int MAX_CLASS_LINES_CEILING = 100_000;

    /** All parts are required and the numbers must be in the image's range. */
    public AnalysisSettings {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(hint, "hint");
        if (maxMethods < 1 || maxMethods > MAX_METHODS_CEILING) {
            throw new IllegalArgumentException("maxMethods out of range");
        }
        if (maxClassLines < 1 || maxClassLines > MAX_CLASS_LINES_CEILING) {
            throw new IllegalArgumentException("maxClassLines out of range");
        }
    }
}
