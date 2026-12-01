package ar.edu.utn.frc.tup.p4.agent.run;

import java.nio.file.Path;
import java.util.Objects;

/**
 * An analysis run: the settings and the host folders the container is given.
 *
 * @param settings  image, limits and tool parameters
 * @param inputDir  host folder with the student project, bound read-only
 * @param outputDir host folder for the summary and the report, bound read-write
 */
public record AnalysisJob(AnalysisSettings settings, Path inputDir, Path outputDir) {

    /** All parts are required. */
    public AnalysisJob {
        Objects.requireNonNull(settings, "settings");
        Objects.requireNonNull(inputDir, "inputDir");
        Objects.requireNonNull(outputDir, "outputDir");
    }
}
