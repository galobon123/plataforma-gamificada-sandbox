package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Checks the root keys of a draft with the rules of {@link GradingYamlParser}
 * and {@link GradingLimits}.
 */
final class GradingRootChecker {

    /** Root key of the schema version. */
    private static final String SCHEMA_VERSION = "schemaVersion";

    /** Root key of the profile. */
    private static final String PROFILE = "profile";

    /** Root key of the suite list. */
    private static final String SUITES = "suites";

    /** Root keys a draft cannot leave out. */
    private static final List<String> REQUIRED_KEYS = List.of(SCHEMA_VERSION, PROFILE, SUITES);

    /** Root key of the execution limits. */
    private static final String LIMITS = "limits";

    /** Root key of the ids reserved by deleted suites. */
    private static final String RETIRED_IDS = "retiredIds";

    /** The root mapping. */
    private final Map<?, ?> root;

    /** The active profile the draft names; null when it names none. */
    private final ProfileLimits profile;

    /** Where the issues go. */
    private final GradingIssueCollector issues;

    /**
     * @param rootMap the root mapping
     * @param policy the profile and limit policy
     * @param collector where the issues go
     */
    GradingRootChecker(final Map<?, ?> rootMap, final GradingProfileLimitPolicy policy,
                       final GradingIssueCollector collector) {
        this.root = rootMap;
        this.issues = collector;
        this.profile = activeProfile(rootMap.get(PROFILE), policy);
    }

    // Null when the draft names no active profile.
    private static ProfileLimits activeProfile(final Object raw, final GradingProfileLimitPolicy policy) {
        if (raw instanceof String name && policy.isSupported(name)) {
            return policy.resolveLimits(name);
        }
        return null;
    }

    /**
     * Checks every root key in YAML order, then the missing required keys.
     */
    void check() {
        for (final Map.Entry<?, ?> entry : root.entrySet()) {
            final String key = String.valueOf(entry.getKey());
            if (GradingYamlParser.ALLOWED_ROOT_KEYS.contains(key)) {
                checkKey(key, entry.getValue());
            } else {
                issues.root(key, GradingRule.UNKNOWN_KEY);
            }
        }
        for (final String key : REQUIRED_KEYS) {
            if (!root.containsKey(key)) {
                issues.root(key, GradingRule.REQUIRED);
            }
        }
    }

    private void checkKey(final String key, final Object value) {
        switch (key) {
            case SCHEMA_VERSION -> checkSchemaVersion(value);
            case PROFILE -> checkProfile(value);
            case "image" -> checkImage(value);
            case LIMITS -> checkLimits(value);
            case SUITES -> checkSuites(value);
            case RETIRED_IDS -> checkRetiredIds(value);
            default -> {
                // Every allowed key has a case above.
            }
        }
    }

    private void checkSchemaVersion(final Object raw) {
        if (raw == null) {
            issues.root(SCHEMA_VERSION, GradingRule.REQUIRED);
        } else if (!(raw instanceof Integer version)) {
            issues.root(SCHEMA_VERSION, GradingRule.INVALID_FORMAT);
        } else if (version != GradingConfig.SUPPORTED_SCHEMA_VERSION) {
            issues.root(SCHEMA_VERSION, GradingRule.UNSUPPORTED_SCHEMA_VERSION,
                    Map.of("supported", GradingConfig.SUPPORTED_SCHEMA_VERSION));
        }
    }

    private void checkProfile(final Object raw) {
        if (raw == null || raw instanceof String text && text.isBlank()) {
            issues.root(PROFILE, GradingRule.REQUIRED);
        } else if (!(raw instanceof String)) {
            issues.root(PROFILE, GradingRule.INVALID_FORMAT);
        } else if (profile == null) {
            issues.root(PROFILE, GradingRule.UNSUPPORTED_PROFILE);
        }
    }

    // A null or blank image is ignored, as the parser does (HU-8.1-T5).
    private void checkImage(final Object raw) {
        if (raw != null && !(raw instanceof String)) {
            issues.root("image", GradingRule.INVALID_FORMAT);
        }
    }

    private void checkLimits(final Object raw) {
        if (raw == null) {
            return;
        }
        if (!(raw instanceof Map<?, ?> limits)) {
            issues.root(LIMITS, GradingRule.INVALID_FORMAT);
            return;
        }
        for (final Object key : limits.keySet()) {
            if (!GradingYamlParser.ALLOWED_LIMITS_KEYS.contains(String.valueOf(key))) {
                issues.root(LIMITS + "." + key, GradingRule.UNKNOWN_KEY);
            }
        }
        checkLimit("timeoutSec", limits.get("timeoutSec"),
                profile == null ? null : profile.minTimeoutSec(), profile == null ? null : profile.maxTimeoutSec());
        checkLimit("memoryMb", limits.get("memoryMb"),
                profile == null ? null : profile.minMemoryMb(), profile == null ? null : profile.maxMemoryMb());
    }

    // Without an active profile there is no bound to compare with.
    private void checkLimit(final String key, final Object raw, final Integer min, final Integer max) {
        final String field = LIMITS + "." + key;
        if (raw == null) {
            return;
        }
        if (!(raw instanceof Integer value)) {
            issues.root(field, GradingRule.INVALID_FORMAT);
        } else if (value <= 0) {
            issues.root(field, GradingRule.NON_POSITIVE, Map.of("min", 1));
        } else if (max != null && value > max) {
            issues.root(field, GradingRule.LIMIT_EXCEEDED, Map.of("max", max));
        } else if (min != null && value < min) {
            issues.root(field, GradingRule.LIMIT_BELOW_MINIMUM, Map.of("min", min));
        }
    }

    // The valid ids of the list, lowercased; what is wrong with the list itself is reported by checkRetiredIds.
    private static Set<String> retiredIdSet(final Object raw) {
        final Set<String> ids = new HashSet<>();
        if (raw instanceof List<?> list) {
            for (final Object item : list) {
                if (item instanceof String id && id.length() <= GradingSuite.MAX_ID_LENGTH
                        && GradingSuite.isValidIdFormat(id)) {
                    ids.add(id.toLowerCase(Locale.ROOT));
                }
            }
        }
        return ids;
    }

    private void checkRetiredIds(final Object raw) {
        if (raw == null) {
            return;
        }
        if (!(raw instanceof List<?> list)) {
            issues.root(RETIRED_IDS, GradingRule.INVALID_FORMAT);
            return;
        }
        if (list.size() > GradingConfig.MAX_RETIRED_IDS) {
            issues.root(RETIRED_IDS, GradingRule.TOO_LONG,
                    Map.of("max", GradingConfig.MAX_RETIRED_IDS, "actual", list.size()));
            return;
        }
        final Set<String> seen = new HashSet<>();
        for (int i = 0; i < list.size(); i++) {
            final String field = RETIRED_IDS + "[" + i + "]";
            if (!(list.get(i) instanceof String id) || id.length() > GradingSuite.MAX_ID_LENGTH
                    || !GradingSuite.isValidIdFormat(id)) {
                issues.root(field, GradingRule.INVALID_FORMAT);
            } else if (!seen.add(id.toLowerCase(Locale.ROOT))) {
                issues.root(field, GradingRule.DUPLICATE_ENTRY);
            }
        }
    }

    private void checkSuites(final Object raw) {
        if (raw == null || raw instanceof List<?> list && list.isEmpty()) {
            issues.root(SUITES, GradingRule.REQUIRED);
        } else if (raw instanceof List<?> suites) {
            new GradingSuiteListChecker(issues, profile == null ? SelectorSyntax.JAVA : profile.syntax(),
                    retiredIdSet(root.get(RETIRED_IDS)),
                    GradingYamlParser.compositionSuiteIds(root.get(GradingYamlParser.SUITE_TO_COMPONENT))).check(suites);
        } else {
            issues.root(SUITES, GradingRule.INVALID_FORMAT);
        }
    }
}
