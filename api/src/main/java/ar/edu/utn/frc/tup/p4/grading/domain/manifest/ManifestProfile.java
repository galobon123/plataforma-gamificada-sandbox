package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

import java.math.BigDecimal;
import java.util.Objects;

/**
 * Runner configuration of one grading profile (spec §4, M5, M6), projected from
 * {@link ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile#toManifestProfile()}.
 *
 * @param image runner image pinned by digest
 * @param cpus CPUs of the runner, greater than 0 and at most {@link ManifestLimits#MAX_CPUS}
 * @param pids process limit, 1 to {@link ManifestLimits#MAX_PIDS}
 * @param defaultTimeoutSec timeout when grading.yml has none, at least 1
 * @param defaultMemoryMb memory when grading.yml has none, at least 1
 * @param kind how the agent executes the image
 */
public record ManifestProfile(String image, BigDecimal cpus, int pids, int defaultTimeoutSec, int defaultMemoryMb,
                              RunnerKind kind) {

    /**
     * A profile of the Java kind, the one every profile had before the kind existed.
     *
     * @param runnerImage runner image pinned by digest
     * @param runnerCpus CPUs of the runner
     * @param runnerPids process limit
     * @param timeoutSec timeout when grading.yml has none
     * @param memoryMb memory when grading.yml has none
     */
    public ManifestProfile(final String runnerImage, final BigDecimal runnerCpus, final int runnerPids,
                           final int timeoutSec, final int memoryMb) {
        this(runnerImage, runnerCpus, runnerPids, timeoutSec, memoryMb, RunnerKind.JUNIT);
    }

    /**
     * Validates every value; messages use the property names.
     */
    public ManifestProfile {
        if (image == null || !RunnerSpec.PINNED_IMAGE.matcher(image).matches()) {
            throw new IllegalArgumentException("image must be pinned as name@sha256:<64 hex>, got " + image);
        }
        // Same bounds as the agent, so a mistyped profile stops the api at startup, not every job.
        ManifestLimits.requireCpus(cpus, "cpus");
        ManifestLimits.requirePids(pids, "pids");
        ManifestLimits.requireAtLeastOne(defaultTimeoutSec, "default-timeout-sec");
        ManifestLimits.requireAtLeastOne(defaultMemoryMb, "default-memory-mb");
        Objects.requireNonNull(kind, "kind");
    }
}
