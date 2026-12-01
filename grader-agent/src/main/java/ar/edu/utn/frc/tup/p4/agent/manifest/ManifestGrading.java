package ar.edu.utn.frc.tup.p4.agent.manifest;

import ar.edu.utn.frc.tup.p4.runner.suites.SuitesSpec;
import java.util.List;
import java.util.Objects;

/**
 * What is graded and how.
 *
 * @param overlay      how the tests are laid over the source
 * @param suites       the suites, in the form the Java runner reads; null for a {@link RunnerKind#VITEST} job
 * @param vitestSuites the suites of a {@link RunnerKind#VITEST} job; empty for a Java job
 */
public record ManifestGrading(Overlay overlay, SuitesSpec suites, List<VitestSuite> vitestSuites) {

    /**
     * Creates the grading of a Java job.
     *
     * @param testsOverlay how the tests are laid over the source
     * @param runnerSuites the suites, in the form the runner reads
     */
    public ManifestGrading(Overlay testsOverlay, SuitesSpec runnerSuites) {
        this(testsOverlay, runnerSuites, List.of());
    }

    /**
     * Creates the grading of a Vitest job.
     *
     * @param testsOverlay how the tests are laid over the source
     * @param suitesOfVitest the suites, at least one
     */
    public ManifestGrading(Overlay testsOverlay, List<VitestSuite> suitesOfVitest) {
        this(testsOverlay, null, suitesOfVitest);
    }

    /** Rejects a missing part, or a job without suites. */
    public ManifestGrading {
        Objects.requireNonNull(overlay, "overlay");
        Objects.requireNonNull(vitestSuites, "vitestSuites");
        vitestSuites = List.copyOf(vitestSuites);
        if (suites == null && vitestSuites.isEmpty()) {
            throw new IllegalArgumentException("a job must have either runner suites or vitest suites");
        }
    }
}
