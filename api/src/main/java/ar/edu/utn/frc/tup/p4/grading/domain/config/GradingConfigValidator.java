package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Validates {@link GradingConfig} according to schema version 1 rules.
 */
public final class GradingConfigValidator {

    private GradingConfigValidator() {
        // Utility class.
    }


    /**
     * @param config the configuration to validate
     * @param policy policy defining maximum allowed limits per profile
     * @throws GradingParseException if any validation rule is violated
     */
    public static void validate(final GradingConfig config, final GradingProfileLimitPolicy policy) {
        if (config == null) {
            throw new InvalidGradingConfigurationException("Grading configuration must not be null");
        }
        validateRoot(config, policy);
        if (config.getLimits() != null) {
            config.getLimits().validate(config.getProfile(), policy);
        }
        validateSuites(config);
        GradingOverlapValidator.validate(config.getSuites());
    }

    private static void validateRoot(final GradingConfig config, final GradingProfileLimitPolicy policy) {
        final Integer schemaVersion = config.getSchemaVersion();
        if (schemaVersion == null) {
            throw new InvalidGradingConfigurationException(null, "schemaVersion",
                    "unsupported version: field 'schemaVersion' is required");
        }
        if (schemaVersion != GradingConfig.SUPPORTED_SCHEMA_VERSION) {
            throw new InvalidGradingConfigurationException(null, "schemaVersion",
                    "unsupported version: field 'schemaVersion' with version " + schemaVersion
                    + " is not compatible (only version " + GradingConfig.SUPPORTED_SCHEMA_VERSION + ")");
        }
        final String profile = config.getProfile();
        if (profile == null || profile.isBlank()) {
            throw new InvalidGradingConfigurationException(null, "profile",
                    "field 'profile' is required and cannot be empty");
        }
        if (policy != null) {
            policy.validateProfile(profile);
        }
    }

    /**
     * Converts a parsed YAML/JSON scalar into points, the way SnakeYAML represents a number
     * literal: {@code Integer}/{@code Long} for an int-looking literal, {@code Double}/{@code Float}
     * for anything with a decimal point.
     * @param raw the raw value read from the source
     * @return the points as a {@link BigDecimal}, or {@code null} if {@code raw} is not a finite number
     */
    static BigDecimal convertToPoints(final Object raw) {
        if (raw instanceof Integer i) {
            return BigDecimal.valueOf(i);
        }
        if (raw instanceof Long l) {
            return BigDecimal.valueOf(l);
        }
        if (raw instanceof Double d && !Double.isNaN(d) && !Double.isInfinite(d)) {
            return BigDecimal.valueOf(d);
        }
        if (raw instanceof Float f && !Float.isNaN(f) && !Float.isInfinite(f)) {
            return BigDecimal.valueOf(f.doubleValue());
        }
        return null;
    }

    private static void validateSuites(final GradingConfig config) {
        final List<GradingSuite> suites = config.getSuites();
        if (suites == null || suites.isEmpty()) {
            throw new InvalidGradingConfigurationException(null, "suites",
                    "field 'suites' is required and must contain at least one suite");
        }
        final Set<String> suiteIds = new HashSet<>();
        for (int i = 0; i < suites.size(); i++) {
            final GradingSuite suite = suites.get(i);
            if (suite == null) {
                throw new InvalidGradingConfigurationException(null, "suites",
                        "field 'suites': suite at index " + i + " cannot be null");
            }
            suite.validate(i);
            if (!suiteIds.add(suite.getId().toLowerCase(Locale.ROOT))) {
                throw new InvalidGradingConfigurationException(suite.getId(), "id",
                        "duplicate suite: field 'id' with value '" + suite.getId() + "' already exists");
            }
            final String id = suite.getId();
            if (config.getRetiredIds().stream().anyMatch(retired -> retired.equalsIgnoreCase(id))) {
                throw new InvalidGradingConfigurationException(id, "id",
                        "retired id: suite id '" + id + "' was used by a deleted suite and cannot be reused");
            }
        }
    }
}
