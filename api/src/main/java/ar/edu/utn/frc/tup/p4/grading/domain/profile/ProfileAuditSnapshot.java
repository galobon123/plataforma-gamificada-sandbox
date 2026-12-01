package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import java.math.BigDecimal;
import java.util.List;

/**
 * Bounded snapshot of a grading profile for persistent audit trails (#403).
 * Contains only safe public configuration attributes, strictly excluding any secrets.
 *
 * @param id profile identifier
 * @param displayName friendly display name
 * @param active whether profile is enabled for grading
 * @param image pinned container runner image
 * @param desktopToolchainImage optional pinned desktop toolchain image
 * @param desktopAlignmentNote optional alignment note between images
 * @param cpus CPU quota
 * @param pids process limit
 * @param minTimeoutSec minimum timeout in seconds
 * @param minMemoryMb minimum memory limit in megabytes
 * @param defaultTimeoutSec default timeout in seconds
 * @param defaultMemoryMb default memory limit in megabytes
 * @param maxTimeoutSec maximum timeout in seconds
 * @param maxMemoryMb maximum memory limit in megabytes
 * @param timeoutOptionsSec available timeout choices
 * @param memoryOptionsMb available memory choices
 * @param cardTypes supported card types
 * @param toolVersion version of the tool the image carries; may be null
 */
public record ProfileAuditSnapshot(
        String id,
        String displayName,
        boolean active,
        String image,
        String desktopToolchainImage,
        String desktopAlignmentNote,
        BigDecimal cpus,
        int pids,
        int minTimeoutSec,
        int minMemoryMb,
        int defaultTimeoutSec,
        int defaultMemoryMb,
        int maxTimeoutSec,
        int maxMemoryMb,
        List<Integer> timeoutOptionsSec,
        List<Integer> memoryOptionsMb,
        List<CardType> cardTypes,
        String toolVersion) {

    /**
     * Creates a bounded snapshot from a {@link GradingProfile}.
     *
     * @param profile the profile to capture
     * @return a snapshot, or null if profile is null
     */
    public static ProfileAuditSnapshot from(final GradingProfile profile) {
        if (profile == null) {
            return null;
        }
        return new ProfileAuditSnapshot(
                profile.id(),
                profile.displayName(),
                profile.active(),
                profile.image(),
                profile.desktopToolchainImage(),
                profile.desktopAlignmentNote(),
                profile.cpus(),
                profile.pids(),
                profile.minTimeoutSec(),
                profile.minMemoryMb(),
                profile.defaultTimeoutSec(),
                profile.defaultMemoryMb(),
                profile.maxTimeoutSec(),
                profile.maxMemoryMb(),
                profile.timeoutOptionsSec(),
                profile.memoryOptionsMb(),
                profile.cardTypes(),
                profile.toolVersion());
    }
}
