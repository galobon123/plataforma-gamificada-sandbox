package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;

/**
 * Fluent builder for creating {@link RunnerSpec} instances pinned by digest.
 */
public final class RunnerSpecTestBuilder {

    /** Default pinned image digest. */
    private static final String DEFAULT_IMAGE =
            "ghcr.io/2026-p4-be/runner@sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private String image = DEFAULT_IMAGE;
    private ManifestLimits limits = ManifestLimitsTestBuilder.aManifestLimits().build();

    private RunnerSpecTestBuilder() {
    }

    /**
     * Entrypoint for builder with default pinned image and limits.
     * @return a new builder
     */
    public static RunnerSpecTestBuilder aRunnerSpec() {
        return new RunnerSpecTestBuilder();
    }

    /**
     * Overrides pinned runner image reference.
     * @param imageRef name@sha256:digest
     * @return this builder
     */
    public RunnerSpecTestBuilder withImage(final String imageRef) {
        this.image = imageRef;
        return this;
    }

    /**
     * Overrides runner limits.
     * @param runnerLimits limits instance
     * @return this builder
     */
    public RunnerSpecTestBuilder withLimits(final ManifestLimits runnerLimits) {
        this.limits = runnerLimits;
        return this;
    }

    /**
     * Builds the validated {@link RunnerSpec}.
     * @return configured runner spec
     */
    public RunnerSpec build() {
        return new RunnerSpec(image, limits);
    }
}
