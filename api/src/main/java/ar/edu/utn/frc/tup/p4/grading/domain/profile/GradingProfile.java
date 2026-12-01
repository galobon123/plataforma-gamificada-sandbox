package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestLimits;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerSpec;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Grading profile catalog domain model.
 *
 * @param id profile identifier
 * @param displayName friendly name
 * @param active whether profile is available
 * @param image runner image pinned by sha256
 * @param desktopToolchainImage optional desktop toolchain image
 * @param desktopAlignmentNote optional alignment note between images
 * @param cpus CPU allocation
 * @param pids process limit
 * @param minTimeoutSec minimum timeout in seconds a grading.yml may ask for
 * @param minMemoryMb minimum memory in MB a grading.yml may ask for
 * @param defaultTimeoutSec default timeout in seconds
 * @param defaultMemoryMb default memory in MB
 * @param maxTimeoutSec maximum timeout in seconds
 * @param maxMemoryMb maximum memory in MB
 * @param timeoutOptionsSec available timeout choices in seconds
 * @param memoryOptionsMb available memory choices in MB
 * @param cardTypes supported card types
 * @param toolVersion optional tool version shipped by the image
 */
public record GradingProfile(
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

    /** Maximum allowed characters for the tool version. */
    public static final int MAX_TOOL_VERSION_LENGTH = 50;

    /** Maximum allowed characters for id. */
    public static final int MAX_ID_LENGTH = 50;

    /** Maximum allowed characters for display name. */
    public static final int MAX_DISPLAY_NAME_LENGTH = 100;

    /** Maximum allowed characters for image references. */
    public static final int MAX_IMAGE_LENGTH = 300;

    /** Regex pattern for valid profile id. */
    public static final Pattern ID_PATTERN = Pattern.compile("^[a-z0-9][a-z0-9-]*$");

    /** Minimum timeout allowed in seconds. */
    public static final int MIN_TIMEOUT_SEC = 1;

    /**
     * Minimum memory allowed in megabytes. The suite JVM gets the memory minus a 160 MB reserve for the runner JVM and
     * native memory, so 256 MB leaves a 96 MB heap: the reserve plus a useful 64 MB heap is 224 MB, rounded up to the
     * smallest catalog option. Confirmed by the Linux measurement (03-aislamiento.md).
     */
    public static final int MIN_MEMORY_MB = 256;

    /** Maximum memory allowed in megabytes. */
    public static final int MAX_MEMORY_MB = 65_536;

    /** Minimum process limit allowed. */
    public static final int MIN_PIDS = 1;

    /** A profile is run by one test framework, so its selectors are of one family. */
    private static final int MAX_SELECTOR_FAMILIES = 1;

    /** Prefix for formatting exception messages. */
    private static final String GOT_PREFIX = ", got: ";

    /** Suffix for formatting character length error messages. */
    private static final String CHARS_SUFFIX = " chars";

    /**
     * Compact constructor validating every catalog profile invariant.
     */
    public GradingProfile {
        if (id == null || !ID_PATTERN.matcher(id).matches() || id.length() > MAX_ID_LENGTH) {
            throw new ProfileInvariantException("id", "id must match " + ID_PATTERN.pattern()
                    + " and max " + MAX_ID_LENGTH + CHARS_SUFFIX + GOT_PREFIX + id);
        }
        if (displayName == null || displayName.isBlank() || displayName.length() > MAX_DISPLAY_NAME_LENGTH) {
            throw new ProfileInvariantException("display_name", "displayName must not be blank and max "
                    + MAX_DISPLAY_NAME_LENGTH + CHARS_SUFFIX);
        }
        if (image == null || !RunnerSpec.PINNED_IMAGE.matcher(image).matches() || image.length() > MAX_IMAGE_LENGTH) {
            throw new ProfileInvariantException("image", "image must be pinned by sha256 digest and max "
                    + MAX_IMAGE_LENGTH + CHARS_SUFFIX + GOT_PREFIX + image);
        }
        if (desktopToolchainImage != null
                && (!RunnerSpec.PINNED_IMAGE.matcher(desktopToolchainImage).matches()
                || desktopToolchainImage.length() > MAX_IMAGE_LENGTH)) {
            throw new ProfileInvariantException("desktop_toolchain_image",
                    "desktopToolchainImage must be pinned by sha256 digest and max "
                    + MAX_IMAGE_LENGTH + CHARS_SUFFIX + GOT_PREFIX + desktopToolchainImage);
        }
        if (cpus == null || cpus.signum() <= 0 || cpus.compareTo(ManifestLimits.MAX_CPUS) > 0) {
            throw new ProfileInvariantException("cpus", "cpus must be greater than 0 and at most "
                    + ManifestLimits.MAX_CPUS + GOT_PREFIX + cpus);
        }
        if (pids < MIN_PIDS || pids > ManifestLimits.MAX_PIDS) {
            throw new ProfileInvariantException("pids", "pids must be between 1 and "
                    + ManifestLimits.MAX_PIDS + GOT_PREFIX + pids);
        }
        if (maxTimeoutSec < MIN_TIMEOUT_SEC || maxTimeoutSec > ManifestSuite.MAX_TIMEOUT_SECONDS) {
            throw new ProfileInvariantException("max_timeout_sec", "maxTimeoutSec must be between 1 and "
                    + ManifestSuite.MAX_TIMEOUT_SECONDS + GOT_PREFIX + maxTimeoutSec);
        }
        if (defaultTimeoutSec < MIN_TIMEOUT_SEC || defaultTimeoutSec > maxTimeoutSec) {
            throw new ProfileInvariantException("default_timeout_sec",
                    "defaultTimeoutSec must be between 1 and maxTimeoutSec ("
                    + maxTimeoutSec + ")" + GOT_PREFIX + defaultTimeoutSec);
        }
        if (minTimeoutSec < MIN_TIMEOUT_SEC || minTimeoutSec > defaultTimeoutSec) {
            throw new ProfileInvariantException("min_timeout_sec",
                    "minTimeoutSec must be between " + MIN_TIMEOUT_SEC + " and defaultTimeoutSec ("
                    + defaultTimeoutSec + ")" + GOT_PREFIX + minTimeoutSec);
        }
        if (maxMemoryMb < MIN_MEMORY_MB || maxMemoryMb > MAX_MEMORY_MB) {
            throw new ProfileInvariantException("max_memory_mb", "maxMemoryMb must be between "
                    + MIN_MEMORY_MB + " and " + MAX_MEMORY_MB + GOT_PREFIX + maxMemoryMb);
        }
        if (defaultMemoryMb < MIN_MEMORY_MB || defaultMemoryMb > maxMemoryMb) {
            throw new ProfileInvariantException("default_memory_mb",
                    "defaultMemoryMb must be between " + MIN_MEMORY_MB + " and maxMemoryMb ("
                    + maxMemoryMb + ")" + GOT_PREFIX + defaultMemoryMb);
        }
        if (minMemoryMb < MIN_MEMORY_MB || minMemoryMb > defaultMemoryMb) {
            throw new ProfileInvariantException("min_memory_mb",
                    "minMemoryMb must be between " + MIN_MEMORY_MB + " and defaultMemoryMb ("
                    + defaultMemoryMb + ")" + GOT_PREFIX + minMemoryMb);
        }
        validateOptions(timeoutOptionsSec, defaultTimeoutSec, minTimeoutSec, maxTimeoutSec,
                "timeoutOptionsSec", "timeout_options_sec");
        timeoutOptionsSec = List.copyOf(timeoutOptionsSec);

        validateOptions(memoryOptionsMb, defaultMemoryMb, minMemoryMb, maxMemoryMb,
                "memoryOptionsMb", "memory_options_mb");
        memoryOptionsMb = List.copyOf(memoryOptionsMb);

        if (cardTypes == null || cardTypes.isEmpty()) {
            throw new ProfileInvariantException("card_types", "cardTypes must not be empty");
        }
        cardTypes = List.copyOf(cardTypes);
        if (toolVersion != null && (toolVersion.isBlank() || toolVersion.length() > MAX_TOOL_VERSION_LENGTH)) {
            throw new ProfileInvariantException("tool_version", "toolVersion must not be blank and max "
                    + MAX_TOOL_VERSION_LENGTH + CHARS_SUFFIX);
        }
        requireOneSelectorFamily(cardTypes);
    }

    // A profile is run by one test framework, so its selectors are all of one family: a mix would be run by one
    // runtime (see runtime) while the selectors of the other family could never match one of its tests.
    private static void requireOneSelectorFamily(final List<CardType> cardTypes) {
        final Set<String> families = cardTypes.stream().flatMap(card -> card.selectors().stream())
                .map(selector -> selector.format().substring(0, selector.format().indexOf('-')))
                .collect(Collectors.toCollection(TreeSet::new));
        if (families.size() > MAX_SELECTOR_FAMILIES) {
            throw new ProfileInvariantException("card_types", "selector formats must all be of one family "
                    + "(" + TestRuntime.familyList() + "), got: " + families);
        }
    }

    private static void validateOptions(final List<Integer> options, final int defaultValue,
                                        final int minValue, final int maxValue, final String field,
                                        final String errorField) {
        if (options == null || options.isEmpty()) {
            throw new ProfileInvariantException(errorField, field + " must not be empty");
        }
        int prev = 0;
        boolean containsDefault = false;
        for (final Integer opt : options) {
            if (opt == null) {
                throw new ProfileInvariantException(errorField, field + " cannot contain nulls");
            }
            if (opt <= prev) {
                throw new ProfileInvariantException(errorField, field + " must be strictly ascending, got "
                        + opt + " after " + prev);
            }
            if (opt < minValue || opt > maxValue) {
                throw new ProfileInvariantException(errorField, field + " options must be within " + minValue + ".."
                        + maxValue + GOT_PREFIX + opt);
            }
            if (opt == defaultValue) {
                containsDefault = true;
            }
            prev = opt;
        }
        if (!containsDefault) {
            throw new ProfileInvariantException(errorField, field + " must contain default value " + defaultValue);
        }
    }

    /**
     * Converts this catalog profile to a {@link ManifestProfile}.
     *
     * @return manifest profile representation
     */
    public ManifestProfile toManifestProfile() {
        return new ManifestProfile(image, cpus, pids, defaultTimeoutSec, defaultMemoryMb, runnerKind());
    }

    /**
     * The test runtime of this profile, from the formats of its selectors ({@link TestRuntime#of}).
     *
     * @return the runtime its jobs are graded with
     */
    public TestRuntime runtime() {
        return TestRuntime.of(cardTypes.stream().flatMap(card -> card.selectors().stream())
                .map(CardSelector::format).toList());
    }

    /**
     * How the agent executes this profile: the kind of its {@link #runtime()}.
     *
     * @return the kind the manifest carries
     */
    public RunnerKind runnerKind() {
        return runtime().kind();
    }
}
