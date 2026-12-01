package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.io.InputStream;
import java.io.Reader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * Parser and validator for {@code grading.yml} schema version 1.
 *
 * <p>Enforces strict schema compliance with exact suite and field attribution.
 */
@SuppressWarnings({"PMD.GodClass", "PMD.AvoidDuplicateLiterals"})
public final class GradingYamlParser implements GradingConfigParser {

    /** Optional root key correlating every suite with the composition component it evaluates. */
    static final String SUITE_TO_COMPONENT = "suite_to_component";

    /** Set of allowed top-level keys in grading.yml root. */
    static final Set<String> ALLOWED_ROOT_KEYS = Set.of(
            "schemaVersion", "profile", "image", "limits", "suites", "retiredIds", SUITE_TO_COMPONENT
    );

    /** Set of allowed keys in limits mapping. */
    static final Set<String> ALLOWED_LIMITS_KEYS = Set.of(
            "timeoutSec", "memoryMb"
    );

    /** Set of allowed keys in suite mapping. */
    static final Set<String> ALLOWED_SUITE_KEYS = Set.of(
            "id", "name", "points", "select", "scoring", "visibility"
    );

    /** Set of allowed keys in select mapping. */
    static final Set<String> ALLOWED_SELECT_KEYS = Set.of(
            "classes", "methods"
    );

    /** Maximum total classes allowed across all suites in a grading configuration. */
    public static final int MAX_TOTAL_CLASSES = 500;

    /** Maximum total methods allowed across all suites in a grading configuration. */
    public static final int MAX_TOTAL_METHODS = 500;

    /** Policy defining maximum allowed limits per profile. */
    private final GradingProfileLimitPolicy limitPolicy;

    /**
     * @param policy custom profile limits policy
     */
    public GradingYamlParser(final GradingProfileLimitPolicy policy) {
        this.limitPolicy = Objects.requireNonNull(policy, "policy must not be null");
    }

    @Override
    public GradingConfig validateAndParse(final String yamlContent) {
        return validateAndParse(yamlContent, this.limitPolicy);
    }

    @Override
    public GradingConfig validateAndParse(final String yamlContent, final GradingProfileLimitPolicy policy) {
        if (yamlContent == null || yamlContent.isBlank()) {
            throw new GradingParseException("Grading YAML content must not be null or blank");
        }
        final GradingProfileLimitPolicy activePolicy = policy != null ? policy : this.limitPolicy;
        return processLoadedYaml(loadYaml(() -> createYaml().load(yamlContent)), activePolicy, false);
    }

    @Override
    public GradingConfig parseStored(final String yamlContent) {
        if (yamlContent == null || yamlContent.isBlank()) {
            throw new GradingParseException("Grading YAML content must not be null or blank");
        }
        return processLoadedYaml(loadYaml(() -> createYaml().load(yamlContent)), null, true);
    }

    @Override
    public GradingConfig validateAndParse(final InputStream inputStream) {
        return validateAndParse(inputStream, this.limitPolicy);
    }

    @Override
    public GradingConfig validateAndParse(final InputStream inputStream, final GradingProfileLimitPolicy policy) {
        if (inputStream == null) {
            throw new GradingParseException("Grading YAML input stream must not be null");
        }
        final GradingProfileLimitPolicy activePolicy = policy != null ? policy : this.limitPolicy;
        return processLoadedYaml(loadYaml(() -> createYaml().load(inputStream)), activePolicy, false);
    }

    @Override
    public GradingConfig validateAndParse(final Reader reader) {
        return validateAndParse(reader, this.limitPolicy);
    }

    @Override
    public GradingConfig validateAndParse(final Reader reader, final GradingProfileLimitPolicy policy) {
        if (reader == null) {
            throw new GradingParseException("Grading YAML reader must not be null");
        }
        final GradingProfileLimitPolicy activePolicy = policy != null ? policy : this.limitPolicy;
        return processLoadedYaml(loadYaml(() -> createYaml().load(reader)), activePolicy, false);
    }

    /**
     * @param yamlContent the YAML content to parse
     * @return parsed and validated {@link GradingConfig}
     * @throws GradingParseException on validation or parse error
     */
    public GradingConfig parse(final String yamlContent) {
        return validateAndParse(yamlContent, this.limitPolicy);
    }

    /**
     * @param yamlContent the YAML content to parse
     * @param policy custom profile limits policy
     * @return parsed and validated {@link GradingConfig}
     * @throws GradingParseException on validation or parse error
     */
    public GradingConfig parse(final String yamlContent, final GradingProfileLimitPolicy policy) {
        return validateAndParse(yamlContent, policy);
    }

    /**
     * @param inputStream the input stream containing YAML
     * @return parsed and validated {@link GradingConfig}
     * @throws GradingParseException if parsing or validation fails
     */
    public GradingConfig parse(final InputStream inputStream) {
        return validateAndParse(inputStream, this.limitPolicy);
    }

    /**
     * @param inputStream the input stream containing YAML
     * @param policy custom profile limits policy
     * @return parsed and validated {@link GradingConfig}
     * @throws GradingParseException if parsing or validation fails
     */
    public GradingConfig parse(final InputStream inputStream, final GradingProfileLimitPolicy policy) {
        return validateAndParse(inputStream, policy);
    }

    /**
     * @param reader the reader containing YAML
     * @return parsed and validated {@link GradingConfig}
     * @throws GradingParseException if parsing or validation fails
     */
    public GradingConfig parse(final Reader reader) {
        return validateAndParse(reader, this.limitPolicy);
    }

    /**
     * @param reader the reader containing YAML
     * @param policy custom profile limits policy
     * @return parsed and validated {@link GradingConfig}
     * @throws GradingParseException if parsing or validation fails
     */
    public GradingConfig parse(final Reader reader, final GradingProfileLimitPolicy policy) {
        return validateAndParse(reader, policy);
    }

    static Yaml createYaml() {
        final LoaderOptions loaderOptions = new LoaderOptions();
        loaderOptions.setAllowDuplicateKeys(false);
        return new Yaml(new SafeConstructor(loaderOptions));
    }

    private Object loadYaml(final YamlSupplier supplier) {
        try {
            return supplier.get();
        } catch (final YAMLException ex) {
            throw new GradingParseException("Invalid grading YAML syntax: " + ex.getMessage(), ex);
        } catch (final IllegalArgumentException | ClassCastException ex) {
            // SnakeYAML lets these escape for an explicit tag whose payload does not fit it
            // (for example "!!int abc"): they are the author's mistake, not a server fault.
            throw new GradingParseException(
                    "Invalid grading YAML syntax: an explicit tag does not match its value", ex);
        }
    }

    private GradingConfig processLoadedYaml(final Object loaded, final GradingProfileLimitPolicy policy,
                                            final boolean isStored) {
        if (loaded == null) {
            throw new GradingParseException("Grading YAML content is empty or contains no document");
        }
        if (!(loaded instanceof Map<?, ?> rootMap)) {
            throw new GradingParseException("Expected grading YAML root to be a mapping");
        }
        return buildAndValidateConfig(rootMap, policy, isStored);
    }

    private GradingConfig buildAndValidateConfig(final Map<?, ?> rootMap,
                                                 final GradingProfileLimitPolicy policy,
                                                 final boolean isStored) {
        validateKeys(rootMap, ALLOWED_ROOT_KEYS, "the root", null);

        final Integer schemaVersion = parseSchemaVersion(rootMap);
        final String profile = parseProfileName(rootMap);
        final ProfileLimits resolvedProfile = policy != null ? policy.resolveLimits(profile) : null;
        final String image = parseImage(rootMap);
        final GradingLimits limits = parseLimits(rootMap, profile, resolvedProfile, policy);
        // A stored grading.yml was validated against its profile when it was saved and is read again without the
        // catalog, so it may use either syntax.
        final SelectorSyntax syntax = isStored ? SelectorSyntax.ANY
                : resolvedProfile == null ? SelectorSyntax.JAVA : resolvedProfile.syntax();
        final List<String> retiredIds = parseRetiredIds(rootMap);
        final List<GradingSuite> suites = parseSuites(rootMap, isStored, syntax);
        rejectRetiredSuiteIds(suites, retiredIds);
        final Map<String, String> suiteToComponent = parseSuiteToComponent(rootMap, suites);

        return new GradingConfig(schemaVersion, profile, image, limits, suites, retiredIds, suiteToComponent);
    }

    static Set<String> compositionSuiteIds(final Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return Set.of();
        }
        final Set<String> ids = new HashSet<>();
        for (final Object key : map.keySet()) {
            if (key instanceof String id) {
                ids.add(id);
            }
        }
        return ids;
    }

    private static SelectorSyntax suiteSyntax(final Map<?, ?> suiteMap, final boolean isStored,
                                              final Set<String> compositionSuiteIds,
                                              final SelectorSyntax defaultSyntax) {
        if (isStored) {
            return SelectorSyntax.ANY;
        }
        final Object rawId = suiteMap.get("id");
        if (rawId instanceof String id && compositionSuiteIds.contains(id.trim())) {
            return SelectorSyntax.ANY;
        }
        return defaultSyntax;
    }

    // Composition (optional key): every suite belongs to exactly one component, so when the key is present it names
    // each suite once and nothing else. It carries no points; the plan rules decide the rest at grading time.
    private static Map<String, String> parseSuiteToComponent(final Map<?, ?> rootMap,
                                                             final List<GradingSuite> suites) {
        final Object raw = rootMap.get(SUITE_TO_COMPONENT);
        if (raw == null) {
            return Map.of();
        }
        if (!(raw instanceof Map<?, ?> map)) {
            throw new InvalidGradingConfigurationException(null, SUITE_TO_COMPONENT,
                    "field '" + SUITE_TO_COMPONENT + "' must map every suite id to a component id");
        }
        final Set<String> suiteIds = new HashSet<>();
        suites.forEach(suite -> suiteIds.add(suite.getId()));
        final Map<String, String> byId = new HashMap<>();
        for (final Map.Entry<?, ?> entry : map.entrySet()) {
            final String field = SUITE_TO_COMPONENT + "." + entry.getKey();
            if (!(entry.getKey() instanceof String suiteId) || !suiteIds.contains(suiteId)) {
                throw new InvalidGradingConfigurationException(null, field,
                        "unknown suite: field '" + field + "' does not name a suite of this file");
            }
            if (!(entry.getValue() instanceof String componentId) || !ComponentIdFormat.matches(componentId)) {
                throw new InvalidGradingConfigurationException(suiteId, field,
                        "invalid component id: field '" + field + "' must match " + ComponentIdFormat.FORMAT);
            }
            byId.put(suiteId, componentId);
        }
        final Map<String, String> ordered = new LinkedHashMap<>();
        for (final GradingSuite suite : suites) {
            final String componentId = byId.get(suite.getId());
            if (componentId == null) {
                throw new InvalidGradingConfigurationException(suite.getId(), SUITE_TO_COMPONENT,
                        "missing suite: field '" + SUITE_TO_COMPONENT + "' must name suite '" + suite.getId() + "'");
            }
            ordered.put(suite.getId(), componentId);
        }
        return ordered;
    }

    // The ids of deleted suites, reserved so that no suite takes one back (optional key).
    private List<String> parseRetiredIds(final Map<?, ?> rootMap) {
        final Object raw = rootMap.get("retiredIds");
        if (raw == null) {
            return List.of();
        }
        if (!(raw instanceof List<?> list)) {
            throw new InvalidGradingConfigurationException(null, "retiredIds",
                    "field 'retiredIds' must be a list of suite ids");
        }
        if (list.size() > GradingConfig.MAX_RETIRED_IDS) {
            throw new InvalidGradingConfigurationException(null, "retiredIds",
                    "field 'retiredIds' has " + list.size() + " ids, at most " + GradingConfig.MAX_RETIRED_IDS);
        }
        final List<String> ids = new ArrayList<>();
        final Set<String> seen = new HashSet<>();
        for (int i = 0; i < list.size(); i++) {
            final String field = "retiredIds[" + i + "]";
            if (!(list.get(i) instanceof String id) || id.length() > GradingSuite.MAX_ID_LENGTH
                    || !GradingSuite.isValidIdFormat(id)) {
                throw new InvalidGradingConfigurationException(null, field,
                        "invalid id: field '" + field + "' must be a suite id of up to " + GradingSuite.MAX_ID_LENGTH
                        + " characters (letters, digits, '.', '_' or '-')");
            }
            if (!seen.add(id.toLowerCase(Locale.ROOT))) {
                throw new InvalidGradingConfigurationException(null, field,
                        "duplicate entry: field '" + field + "' repeats id '" + id + "'");
            }
            ids.add(id);
        }
        return ids;
    }

    private static void rejectRetiredSuiteIds(final List<GradingSuite> suites, final List<String> retiredIds) {
        if (retiredIds.isEmpty()) {
            return;
        }
        final Set<String> retired = new HashSet<>();
        retiredIds.forEach(id -> retired.add(id.toLowerCase(Locale.ROOT)));
        for (final GradingSuite suite : suites) {
            final String id = suite.getId();
            if (retired.contains(id.toLowerCase(Locale.ROOT))) {
                throw new InvalidGradingConfigurationException(id, "id",
                        "retired id: suite id '" + id + "' was used by a deleted suite and cannot be reused");
            }
        }
    }

    private Integer parseSchemaVersion(final Map<?, ?> rootMap) {
        final Object raw = rootMap.get("schemaVersion");
        if (raw == null) {
            throw new InvalidGradingConfigurationException(null, "schemaVersion",
                    "unsupported version: field 'schemaVersion' is required");
        }
        if (!(raw instanceof Integer version)) {
            throw new InvalidGradingConfigurationException(null, "schemaVersion",
                    "unsupported version: field 'schemaVersion' must be an integer");
        }
        if (version != GradingConfig.SUPPORTED_SCHEMA_VERSION) {
            throw new InvalidGradingConfigurationException(null, "schemaVersion",
                    "unsupported version: field 'schemaVersion' with version " + version
                    + " is not compatible (only version " + GradingConfig.SUPPORTED_SCHEMA_VERSION + ")");
        }
        return version;
    }

    private String parseProfileName(final Map<?, ?> rootMap) {
        final Object raw = rootMap.get("profile");
        if (!(raw instanceof String str) || str.isBlank()) {
            throw new InvalidGradingConfigurationException(null, "profile",
                    "field 'profile' is required and cannot be empty");
        }
        return str.trim();
    }

    private String parseImage(final Map<?, ?> rootMap) {
        if (!rootMap.containsKey("image")) {
            return null;
        }
        final Object raw = rootMap.get("image");
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof String str)) {
            throw new InvalidGradingConfigurationException(null, "image",
                    "field 'image' must be text");
        }
        if (str.isBlank()) {
            return null;
        }
        return str.trim();
    }

    private GradingLimits parseLimits(final Map<?, ?> rootMap, final String profile,
                                      final ProfileLimits resolvedProfile,
                                      final GradingProfileLimitPolicy policy) {
        final Object raw = rootMap.get("limits");
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Map<?, ?> limitsMap)) {
            throw new InvalidGradingConfigurationException(null, "limits",
                    "field 'limits' must be a mapping");
        }
        validateKeys(limitsMap, ALLOWED_LIMITS_KEYS, "'limits'", null);

        final Integer timeoutSec = parseLimitInteger(limitsMap, "timeoutSec", "limits.timeoutSec");
        if (timeoutSec != null && policy != null) {
            final int maxTimeout = resolvedProfile != null
                    ? resolvedProfile.maxTimeoutSec()
                    : policy.getMaxTimeoutSec(profile);
            if (timeoutSec > maxTimeout) {
                throw new InvalidGradingConfigurationException(null, "limits.timeoutSec",
                        "limit exceeded: field 'limits.timeoutSec' (" + timeoutSec
                        + "s) exceeds the profile maximum '" + profile + "' (" + maxTimeout + "s)");
            }
        }
        final Integer memoryMb = parseLimitInteger(limitsMap, "memoryMb", "limits.memoryMb");
        if (memoryMb != null && policy != null) {
            final int maxMemory = resolvedProfile != null
                    ? resolvedProfile.maxMemoryMb()
                    : policy.getMaxMemoryMb(profile);
            if (memoryMb > maxMemory) {
                throw new InvalidGradingConfigurationException(null, "limits.memoryMb",
                        "limit exceeded: field 'limits.memoryMb' (" + memoryMb
                        + "MB) exceeds the profile maximum '" + profile + "' (" + maxMemory + "MB)");
            }
        }
        return new GradingLimits(timeoutSec, memoryMb);
    }

    private Integer parseLimitInteger(final Map<?, ?> limitsMap, final String key,
                                      final String fieldName) {
        final Object raw = limitsMap.get(key);
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof Integer val)) {
            throw new InvalidGradingConfigurationException(null, fieldName,
                    "limit exceeded: field '" + fieldName + "' must be an integer greater than 0");
        }
        if (val <= 0) {
            throw new InvalidGradingConfigurationException(null, fieldName,
                    "limit exceeded: field '" + fieldName + "' must be greater than 0");
        }
        return val;
    }

    private List<GradingSuite> parseSuites(final Map<?, ?> rootMap, final boolean isStored,
                                           final SelectorSyntax syntax) {
        final Object raw = rootMap.get("suites");
        if (raw == null) {
            throw new InvalidGradingConfigurationException(null, "suites",
                    "field 'suites' is required and must contain at least one suite");
        }
        if (!(raw instanceof List<?> suitesList) || suitesList.isEmpty()) {
            throw new InvalidGradingConfigurationException(null, "suites",
                    "field 'suites' is required and must contain at least one suite");
        }

        final List<GradingSuite> suites = new ArrayList<>();
        final Set<String> suiteIds = new HashSet<>();
        final Set<String> compositionSuiteIds = compositionSuiteIds(rootMap.get(SUITE_TO_COMPONENT));

        for (int i = 0; i < suitesList.size(); i++) {
            final Object item = suitesList.get(i);
            if (!(item instanceof Map<?, ?> suiteMap)) {
                throw new InvalidGradingConfigurationException(null, "suites",
                        "field 'suites': suite at index " + i + " cannot be null");
            }
            final SelectorSyntax suiteSyntax = suiteSyntax(suiteMap, isStored, compositionSuiteIds, syntax);
            final GradingSuite suite = parseSingleSuite(suiteMap, i, suiteIds, suiteSyntax, isStored);
            suites.add(suite);
        }

        final int totalClasses = suites.stream()
                .filter(s -> s.getSelect() != null && s.getSelect().getClasses() != null)
                .mapToInt(s -> s.getSelect().getClasses().size())
                .sum();
        if (totalClasses > MAX_TOTAL_CLASSES) {
            throw new InvalidGradingConfigurationException(null, "suites",
                    "limit exceeded: field 'suites' contains " + totalClasses
                    + " classes in total and the maximum allowed is " + MAX_TOTAL_CLASSES);
        }

        final int totalMethods = suites.stream()
                .filter(s -> s.getSelect() != null && s.getSelect().getMethods() != null)
                .mapToInt(s -> s.getSelect().getMethods().size())
                .sum();
        if (totalMethods > MAX_TOTAL_METHODS) {
            throw new InvalidGradingConfigurationException(null, "suites",
                    "limit exceeded: field 'suites' contains " + totalMethods
                    + " methods in total and the maximum allowed is " + MAX_TOTAL_METHODS);
        }

        if (!isStored) {
            GradingOverlapValidator.validate(suites);
        }
        return suites;
    }

    private GradingSuite parseSingleSuite(final Map<?, ?> suiteMap, final int index,
                                          final Set<String> suiteIds, final SelectorSyntax syntax,
                                          final boolean isStored) {
        final String suiteId = extractStringProperty(suiteMap, "id");
        final String suiteName = extractStringProperty(suiteMap, "name");
        final String label = (suiteName != null)
                ? (suiteId != null ? suiteId + " ('" + GradingSuite.boundedName(suiteName) + "')" : "at index " + index)
                : (suiteId != null ? suiteId : "at index " + index);
        final String inSuite = " in suite '" + label + "'";

        validateKeys(suiteMap, ALLOWED_SUITE_KEYS, "suite '" + label + "'", suiteId);

        if (suiteId == null) {
            throw new InvalidGradingConfigurationException(null, "id",
                    "field 'id' is required in the suite at index " + index);
        }
        if (!suiteIds.add(suiteId.toLowerCase(Locale.ROOT))) {
            throw new InvalidGradingConfigurationException(suiteId, "id",
                    "duplicate suite: field 'id' with value '" + suiteId + "' already exists");
        }
        if (suiteName == null) {
            throw new InvalidGradingConfigurationException(suiteId, "name",
                    "field 'name' is required" + inSuite);
        }

        final BigDecimal points = parsePoints(suiteMap, suiteId, inSuite);
        final ScoringMode scoring = parseScoring(suiteMap, suiteId, inSuite);
        final GradingSelect select = parseSelect(suiteMap, suiteId, inSuite, syntax);
        final SuiteVisibility visibility = parseVisibility(suiteMap, suiteId, inSuite);

        final GradingSuite suite = new GradingSuite(suiteId, suiteName, points, select, scoring, visibility);
        // A stored grading.yml predates the cap on the name, so only a new config is held to it.
        suite.validate(index, !isStored);
        return suite;
    }

    private SuiteVisibility parseVisibility(final Map<?, ?> suiteMap, final String suiteId,
                                            final String inSuite) {
        if (!suiteMap.containsKey("visibility")) {
            return SuiteVisibility.TESTS;
        }
        final Object raw = suiteMap.get("visibility");
        if (raw == null) {
            return SuiteVisibility.TESTS;
        }
        if (raw instanceof String str && SuiteVisibility.isValid(str)) {
            return SuiteVisibility.fromValue(str);
        }
        throw new InvalidGradingConfigurationException(suiteId, "visibility",
                "unknown visibility: field 'visibility' with value '" + raw
                + "'" + inSuite + ". Allowed: tests, status, score");
    }

    private BigDecimal parsePoints(final Map<?, ?> suiteMap, final String suiteId,
                                   final String inSuite) {
        final Object raw = suiteMap.get("points");
        if (raw == null) {
            throw new InvalidGradingConfigurationException(suiteId, "points",
                    "invalid points: field 'points'" + inSuite + " is required");
        }
        final BigDecimal points = GradingConfigValidator.convertToPoints(raw);
        if (points == null) {
            throw new InvalidGradingConfigurationException(suiteId, "points",
                    "invalid points: field 'points'" + inSuite + " must be a number greater than 0");
        }
        if (points.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidGradingConfigurationException(suiteId, "points",
                    "invalid points: field 'points'" + inSuite + " must be greater than 0");
        }
        return points;
    }

    private ScoringMode parseScoring(final Map<?, ?> suiteMap, final String suiteId,
                                     final String inSuite) {
        final Object raw = suiteMap.get("scoring");
        if (!(raw instanceof String str) || !ScoringMode.isValid(str)) {
            throw new InvalidGradingConfigurationException(suiteId, "scoring",
                    "unknown model: field 'scoring' with value '" + raw
                    + "'" + inSuite + ". Allowed: proportional, all_or_nothing");
        }
        return ScoringMode.fromValue(str);
    }

    private GradingSelect parseSelect(final Map<?, ?> suiteMap, final String suiteId,
                                      final String inSuite, final SelectorSyntax syntax) {
        final Object raw = suiteMap.get("select");
        if (raw == null) {
            throw new InvalidGradingConfigurationException(suiteId, "select",
                    "suite without selection: field 'select'" + inSuite + " is required");
        }
        if (!(raw instanceof Map<?, ?> selectMap)) {
            throw new InvalidGradingConfigurationException(suiteId, "select",
                    "suite without selection: field 'select'" + inSuite + " must be a mapping");
        }
        validateKeys(selectMap, ALLOWED_SELECT_KEYS, "'select'" + inSuite, suiteId);

        final List<String> classes = parseSelectClasses(selectMap, suiteId, inSuite);
        final List<String> methods = parseSelectMethods(selectMap, suiteId, inSuite);

        return new GradingSelect(classes, methods, syntax);
    }

    private List<String> parseSelectClasses(final Map<?, ?> selectMap, final String suiteId,
                                            final String inSuite) {
        final Object raw = selectMap.get("classes");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw new InvalidGradingConfigurationException(suiteId, "select.classes",
                    "suite without selection: field 'select.classes'" + inSuite + " cannot be empty");
        }
        final List<String> result = new ArrayList<>();
        final Set<String> localSeen = new HashSet<>();
        for (final Object item : list) {
            if (!(item instanceof String str) || str.isBlank()) {
                throw new InvalidGradingConfigurationException(suiteId, "select.classes",
                        "suite without selection: class in field 'select.classes'" + inSuite + " cannot be empty");
            }
            final String normalized = str.trim();
            if (!localSeen.add(normalized)) {
                throw new InvalidGradingConfigurationException(suiteId, "select.classes",
                        "local conflict: field 'select.classes'" + inSuite
                        + ": class '" + normalized + "' duplicated in the same suite");
            }
            result.add(normalized);
        }
        return result;
    }

    @SuppressWarnings("PMD.ReturnEmptyCollectionRatherThanNull")
    private List<String> parseSelectMethods(final Map<?, ?> selectMap, final String suiteId,
                                            final String inSuite) {
        final Object raw = selectMap.get("methods");
        if (raw == null) {
            return null;
        }
        if (!(raw instanceof List<?> list)) {
            throw new InvalidGradingConfigurationException(suiteId, "select.methods",
                    "field 'select.methods'" + inSuite + " must be a list");
        }
        final List<String> result = new ArrayList<>();
        final Set<String> localSeen = new HashSet<>();
        for (final Object item : list) {
            if (!(item instanceof String str) || str.isBlank()) {
                throw new InvalidGradingConfigurationException(suiteId, "select.methods",
                        "suite without selection: method in field 'select.methods'" + inSuite + " cannot be empty");
            }
            final String normalized = str.trim();
            if (!localSeen.add(normalized)) {
                throw new InvalidGradingConfigurationException(suiteId, "select.methods",
                        "local conflict: field 'select.methods'" + inSuite
                        + ": method '" + normalized + "' duplicated in the same suite");
            }
            result.add(normalized);
        }
        return result;
    }

    private void validateKeys(final Map<?, ?> map, final Set<String> allowedKeys,
                              final String contextDescription, final String suiteId) {
        for (final Object rawKey : map.keySet()) {
            final String key = String.valueOf(rawKey);
            if (!allowedKeys.contains(key)) {
                throw new InvalidGradingConfigurationException(suiteId, key,
                        "unknown key: field '" + key + "' not recognized in " + contextDescription);
            }
        }
    }

    private String extractStringProperty(final Map<?, ?> map, final String key) {
        final Object val = map.get(key);
        if (val instanceof String str && !str.isBlank()) {
            return str.trim();
        }
        return null;
    }

    /**
     * Functional interface for supplier that loads YAML content.
     */
    @FunctionalInterface
    private interface YamlSupplier {
        /**
         * @return loaded YAML object
         */
        Object get();
    }
}
