package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Runner image and limits of a manifest (spec §3, M5).
 *
 * @param image runner image pinned by digest
 * @param limits the six runner limits
 * @param kind how the agent executes the image
 */
public record RunnerSpec(String image, ManifestLimits limits, RunnerKind kind) {

    /** An image reference pinned by a sha256 digest. */
    public static final Pattern PINNED_IMAGE = Pattern.compile(".+@sha256:[0-9a-f]{64}");

    /**
     * A runner of the Java kind, the one every manifest had before the kind existed.
     *
     * @param runnerImage runner image pinned by digest
     * @param runnerLimits the six runner limits
     */
    public RunnerSpec(final String runnerImage, final ManifestLimits runnerLimits) {
        this(runnerImage, runnerLimits, RunnerKind.JUNIT);
    }

    /**
     * Validates the image and requires the limits.
     */
    public RunnerSpec {
        if (image == null || !PINNED_IMAGE.matcher(image).matches()) {
            throw new IllegalArgumentException("runner.image must be pinned as name@sha256:<64 hex>, got " + image);
        }
        Objects.requireNonNull(limits, "runner.limits");
        Objects.requireNonNull(kind, "runner.kind");
    }
}
