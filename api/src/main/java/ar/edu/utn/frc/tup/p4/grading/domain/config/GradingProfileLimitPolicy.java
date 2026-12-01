package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/**
 * Defines maximum resource limits allowed per language profile for grading.
 *
 * <p>Backed by the live {@link GradingProfileCatalog} (existence and active
 * state are enforced) or, through {@link #frozen}, by the limits a job froze
 * when it was accepted.
 */
public final class GradingProfileLimitPolicy {

    /** Finds a profile by id, regardless of its active state; where the profiles come from. */
    private final Function<String, Optional<Known>> lookup;

    /** Ids of the supported (active) profiles. */
    private final Supplier<Set<String>> supported;

    /** The profile the job was accepted with; null when the policy is backed by the live catalog. */
    private final String frozenProfileId;

    private GradingProfileLimitPolicy(final Function<String, Optional<Known>> profileLookup,
                                      final Supplier<Set<String>> supportedIds,
                                      final String acceptedProfileId) {
        this.lookup = profileLookup;
        this.supported = supportedIds;
        this.frozenProfileId = acceptedProfileId;
    }

    /**
     * What the policy knows about one profile.
     *
     * @param active whether the profile accepts new work
     * @param limits the bounds of the profile
     */
    private record Known(boolean active, ProfileLimits limits) {
    }

    /**
     * Creates policy backed by the profile catalog.
     *
     * @param profileCatalog catalog port
     */
    public GradingProfileLimitPolicy(final GradingProfileCatalog profileCatalog) {
        this(catalogLookup(Objects.requireNonNull(profileCatalog, "catalog must not be null")),
                () -> profileCatalog.findActive().stream()
                        .map(GradingProfile::id)
                        .collect(Collectors.toUnmodifiableSet()),
                null);
    }

    private static Function<String, Optional<Known>> catalogLookup(final GradingProfileCatalog catalog) {
        return id -> catalog.find(id).map(profile -> new Known(profile.active(),
                new ProfileLimits(profile.minTimeoutSec(), profile.minMemoryMb(),
                        profile.maxTimeoutSec(), profile.maxMemoryMb(),
                        SelectorSyntax.of(profile))));
    }

    /**
     * Creates a policy over the limits a job froze at accept (HU-12.3-T2). The catalog is not consulted: the
     * profile counts as active however the catalog changed since, and no other profile is supported.
     *
     * @param profileId the profile the job was accepted with
     * @param snapshot the catalog data frozen on the job
     * @return a policy whose only profile is the frozen one
     */
    public static GradingProfileLimitPolicy frozen(final String profileId, final ToolSnapshot snapshot) {
        Objects.requireNonNull(profileId, "profileId");
        final Known known = new Known(true, new ProfileLimits(0, 0, snapshot.maxTimeoutSec(), snapshot.maxMemoryMb(),
                snapshot.selectorSyntax() == null ? SelectorSyntax.ANY
                        : SelectorSyntax.valueOf(snapshot.selectorSyntax())));
        return new GradingProfileLimitPolicy(id -> profileId.equals(id) ? Optional.of(known) : Optional.empty(),
                () -> Set.of(profileId), profileId);
    }

    /**
     * Checks if the profile is registered and active.
     *
     * @param profile the profile identifier
     * @return true if the profile is active; false otherwise
     */
    public boolean isSupported(final String profile) {
        if (profile == null || profile.isBlank()) {
            return false;
        }
        return lookup.apply(profile.trim()).map(Known::active).orElse(false);
    }

    /**
     * Resolves the limits of a profile that exists and is active.
     *
     * @param profile the profile identifier
     * @return the bounds of the active profile
     * @throws UnsupportedProfileException if unregistered or inactive
     * @throws InvalidGradingConfigurationException if the profile is blank
     */
    public ProfileLimits resolveLimits(final String profile) {
        final String name = (profile == null || profile.isBlank()) ? "empty" : "'" + profile.trim() + "'";
        if (profile == null || profile.isBlank()) {
            throw new InvalidGradingConfigurationException(null, "profile",
                    "unsupported profile: profile " + name + " not recognized in the profile catalog");
        }
        final Optional<Known> found = lookup.apply(profile.trim());
        if (found.isEmpty() && frozenProfileId != null) {
            throw new UnsupportedProfileException("grading.yml declares profile " + name
                    + " but the job was accepted with profile '" + frozenProfileId + "'");
        }
        if (found.isEmpty()) {
            throw new UnsupportedProfileException(
                    "unsupported profile: profile " + name + " not recognized in the profile catalog");
        }
        if (!found.get().active()) {
            throw new UnsupportedProfileException(
                    "unsupported profile: profile " + name + " is inactive in the catalog");
        }
        return found.get().limits();
    }

    /**
     * Validates that the profile exists and is active.
     *
     * @param profile the profile identifier
     * @throws InvalidGradingConfigurationException if unregistered or inactive
     */
    public void validateProfile(final String profile) {
        resolveLimits(profile);
    }

    /**
     * Returns the maximum timeout in seconds allowed for the given profile.
     *
     * @param profile the profile identifier
     * @return maximum timeout in seconds
     * @throws InvalidGradingConfigurationException if unregistered or inactive
     */
    public int getMaxTimeoutSec(final String profile) {
        return resolveLimits(profile).maxTimeoutSec();
    }

    /**
     * Returns the maximum memory in megabytes allowed for the given profile.
     *
     * @param profile the profile identifier
     * @return maximum memory in megabytes
     * @throws InvalidGradingConfigurationException if unregistered or inactive
     */
    public int getMaxMemoryMb(final String profile) {
        return resolveLimits(profile).maxMemoryMb();
    }

    /**
     * Returns the unmodifiable set of active profile identifiers.
     *
     * @return set of active profile identifiers
     */
    public Set<String> getSupportedProfiles() {
        return supported.get();
    }
}
