package ar.edu.utn.frc.tup.p4.agent.manifest;

import ar.edu.utn.frc.tup.p4.agent.run.RunnerLimits;
import java.util.Objects;
import java.util.OptionalLong;

/**
 * The runner container the job asks for.
 *
 * @param image          reference pinned by digest
 * @param limits         resource limits of the container
 * @param maxResultBytes cap of results.json, positive and not range-checked
 * @param maxTarballBytes optional cap of source.tar and tests.tar from manifest
 * @param kind           how the image is executed
 */
public record ManifestRunner(String image, RunnerLimits limits, long maxResultBytes, OptionalLong maxTarballBytes,
                             RunnerKind kind) {

    /** Smallest cap the manifest may carry; the pipeline checks the rest. */
    public static final long MIN_RESULT_BYTES = 1;
    /** Smallest tarball cap the manifest may carry. */
    public static final long MIN_TARBALL_BYTES = 1;
    /** Hard ceiling of the in-memory download, apart from the default cap. */
    public static final long MAX_TARBALL_BYTES = 64L * 1024 * 1024;

    /**
     * Creates the runner of a {@link RunnerKind#JUNIT} job, the only kind there was before the manifest named it.
     *
     * @param runnerImage    reference pinned by digest
     * @param runnerLimits   resource limits of the container
     * @param resultBytes    cap of results.json
     * @param tarballBytes   optional cap of the tarballs
     */
    public ManifestRunner(String runnerImage, RunnerLimits runnerLimits, long resultBytes,
                          OptionalLong tarballBytes) {
        this(runnerImage, runnerLimits, resultBytes, tarballBytes, RunnerKind.JUNIT);
    }

    /** Rejects a missing part or a cap out of range. */
    public ManifestRunner {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(limits, "limits");
        Objects.requireNonNull(maxTarballBytes, "maxTarballBytes");
        Objects.requireNonNull(kind, "kind");
        if (maxResultBytes < MIN_RESULT_BYTES) {
            throw new IllegalArgumentException("maxResultBytes must be positive");
        }
        if (maxTarballBytes.isPresent()) {
            checkTarballBytes(maxTarballBytes.getAsLong());
        }
    }

    private static void checkTarballBytes(long bytes) {
        if (bytes < MIN_TARBALL_BYTES) {
            throw new IllegalArgumentException("maxTarballBytes must be positive");
        }
        if (bytes > MAX_TARBALL_BYTES) {
            throw new IllegalArgumentException("maxTarballBytes must be at most " + MAX_TARBALL_BYTES);
        }
    }
}
