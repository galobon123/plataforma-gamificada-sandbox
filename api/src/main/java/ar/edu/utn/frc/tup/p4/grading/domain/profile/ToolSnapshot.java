package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import ar.edu.utn.frc.tup.p4.grading.domain.config.SelectorSyntax;

import java.math.BigDecimal;

/**
 * Catalog data frozen on a grading job when it is accepted (HU-12.3-T2).
 *
 * @param image runner image pinned by sha256
 * @param toolVersion tool version of the catalog profile; may be null
 * @param cpus CPU allocation
 * @param pids process limit
 * @param timeoutSec default timeout in seconds
 * @param memoryMb default memory in MB
 * @param maxTimeoutSec maximum timeout a grading.yml may ask for, in seconds
 * @param maxMemoryMb maximum memory a grading.yml may ask for, in MB
 * @param selectorSyntax name of the {@code SelectorSyntax} of the profile; null on a snapshot frozen before it was
 *                       recorded, which validates with either syntax
 */
public record ToolSnapshot(
        String image,
        String toolVersion,
        BigDecimal cpus,
        int pids,
        int timeoutSec,
        int memoryMb,
        int maxTimeoutSec,
        int maxMemoryMb,
        String selectorSyntax) {

    /**
     * A snapshot without a recorded selector syntax.
     *
     * @param image runner image
     * @param toolVersion tool version; may be null
     * @param cpus CPU allocation
     * @param pids process limit
     * @param timeoutSec default timeout in seconds
     * @param memoryMb default memory in MB
     * @param maxTimeoutSec maximum timeout in seconds
     * @param maxMemoryMb maximum memory in MB
     */
    public ToolSnapshot(final String image, final String toolVersion, final BigDecimal cpus, final int pids,
                        final int timeoutSec, final int memoryMb, final int maxTimeoutSec, final int maxMemoryMb) {
        this(image, toolVersion, cpus, pids, timeoutSec, memoryMb, maxTimeoutSec, maxMemoryMb, null);
    }

    /**
     * Captures what a job must keep from a catalog profile.
     *
     * @param profile the catalog profile read at accept time
     * @return its image, tool version, default limits and maxima
     */
    public static ToolSnapshot of(final GradingProfile profile) {
        // Defaults, not grading.yml limits: those travel with the job's own grading_config. The maxima are what
        // dispatch validates that grading.yml against, so a later catalog change cannot reject an accepted job.
        return new ToolSnapshot(profile.image(), profile.toolVersion(), profile.cpus(), profile.pids(),
                profile.defaultTimeoutSec(), profile.defaultMemoryMb(), profile.maxTimeoutSec(),
                profile.maxMemoryMb(), SelectorSyntax.of(profile).name());
    }
}
