package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Root immutable configuration object for grading.yml schema version 1.
 */
public final class GradingConfig {

    /** Supported schema version for v1. */
    public static final int SUPPORTED_SCHEMA_VERSION = 1;

    /** Largest accepted {@code grading.yml} in UTF-8 bytes, as in the dispatch. */
    public static final int MAX_YAML_BYTES = 256 * 1024;

    /** Most ids a configuration can reserve for deleted suites. */
    public static final int MAX_RETIRED_IDS = 1000;

    /** Schema version number (e.g. 1). */
    private final Integer schemaVersion;

    /** Evaluation profile identifier (e.g. "java21-junit"). */
    private final String profile;

    /** Runner Docker image reference (digest or tag). */
    private final String image;

    /** Optional execution limits. */
    private final GradingLimits limits;

    /** Unmodifiable list of evaluation test suites. */
    private final List<GradingSuite> suites;

    /** Ids of deleted suites that no suite can take back (optional, empty by default). */
    private final List<String> retiredIds;

    /** Suite id to the composition component it evaluates; empty for a v1 (non-composition) file. */
    private final Map<String, String> suiteToComponent;

    /**
     * Creates immutable configuration with defensive copy of suites.
     *
     * @param newSchemaVersion schema version number
     * @param newProfile evaluation profile identifier
     * @param newImage runner Docker image reference
     * @param newLimits optional execution limits
     * @param newSuites list of evaluation test suites
     */
    public GradingConfig(final Integer newSchemaVersion, final String newProfile,
                         final String newImage, final GradingLimits newLimits,
                         final List<GradingSuite> newSuites) {
        this(newSchemaVersion, newProfile, newImage, newLimits, newSuites, List.of());
    }

    /**
     * Creates a configuration that also reserves the ids of deleted suites.
     *
     * @param newSchemaVersion schema version number
     * @param newProfile evaluation profile identifier
     * @param newImage runner Docker image reference
     * @param newLimits optional execution limits
     * @param newSuites list of evaluation test suites
     * @param newRetiredIds ids no suite can use any more
     */
    public GradingConfig(final Integer newSchemaVersion, final String newProfile,
                         final String newImage, final GradingLimits newLimits,
                         final List<GradingSuite> newSuites, final List<String> newRetiredIds) {
        this(newSchemaVersion, newProfile, newImage, newLimits, newSuites, newRetiredIds, Map.of());
    }

    /**
     * Creates a configuration whose suites belong to the components of a composition.
     *
     * @param newSchemaVersion schema version number
     * @param newProfile evaluation profile identifier
     * @param newImage runner Docker image reference
     * @param newLimits optional execution limits
     * @param newSuites list of evaluation test suites
     * @param newRetiredIds ids no suite can use any more
     * @param newSuiteToComponent suite id to component id, in suite order; empty for a v1 file
     */
    public GradingConfig(final Integer newSchemaVersion, final String newProfile,
                         final String newImage, final GradingLimits newLimits,
                         final List<GradingSuite> newSuites, final List<String> newRetiredIds,
                         final Map<String, String> newSuiteToComponent) {
        this.suiteToComponent = newSuiteToComponent != null
                ? Collections.unmodifiableMap(new LinkedHashMap<>(newSuiteToComponent)) : Map.of();
        this.retiredIds = newRetiredIds != null ? List.copyOf(newRetiredIds) : List.of();
        this.schemaVersion = newSchemaVersion;
        this.profile = newProfile;
        this.image = newImage;
        this.limits = newLimits;
        this.suites = newSuites != null ? List.copyOf(newSuites) : List.of();
    }

    /**
     * Default constructor for empty configuration.
     */
    public GradingConfig() {
        this(null, null, null, null, List.of());
    }

    /**
     * Validates this configuration against schema version 1 and profile rules.
     *
     * @param policy policy defining maximum allowed limits per profile
     * @throws GradingParseException if any validation rule is violated
     */
    public void validate(final GradingProfileLimitPolicy policy) {
        GradingConfigValidator.validate(this, policy);
    }

    /**
     * @return schema version number
     */
    public Integer getSchemaVersion() {
        return schemaVersion;
    }

    /**
     * @return evaluation profile identifier
     */
    public String getProfile() {
        return profile;
    }

    /**
     * @return runner Docker image reference declarada (deprecado, se ignora)
     */
    public String getImage() {
        return image;
    }

    /**
     * @return optional execution limits
     */
    public GradingLimits getLimits() {
        return limits;
    }

    /**
     * @return unmodifiable list of evaluation test suites
     */
    public List<GradingSuite> getSuites() {
        return suites;
    }

    /**
     * @return unmodifiable list of ids reserved by deleted suites
     */
    public List<String> getRetiredIds() {
        return retiredIds;
    }

    /**
     * @return suite id to the composition component it evaluates, in suite order; empty for a v1 file
     */
    public Map<String, String> getSuiteToComponent() {
        return suiteToComponent;
    }

    @Override
    public boolean equals(final Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        final GradingConfig that = (GradingConfig) o;
        return Objects.equals(schemaVersion, that.schemaVersion)
                && Objects.equals(profile, that.profile)
                && Objects.equals(image, that.image)
                && Objects.equals(limits, that.limits)
                && Objects.equals(suites, that.suites)
                && Objects.equals(retiredIds, that.retiredIds)
                && Objects.equals(suiteToComponent, that.suiteToComponent);
    }

    @Override
    public int hashCode() {
        return Objects.hash(schemaVersion, profile, image, limits, suites, retiredIds, suiteToComponent);
    }

    @Override
    public String toString() {
        return "GradingConfig{"
                + "schemaVersion=" + schemaVersion
                + ", profile='" + profile + '\''
                + ", image='" + image + '\''
                + ", limits=" + limits
                + ", suites=" + suites
                + ", retiredIds=" + retiredIds
                + ", suiteToComponent=" + suiteToComponent
                + '}';
    }
}
