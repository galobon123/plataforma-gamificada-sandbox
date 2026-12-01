package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Immutable test suite definition in grading.yml.
 */
public final class GradingSuite {

    /** Maximum allowed characters in a suite id. */
    public static final int MAX_ID_LENGTH = 64;

    /** Maximum length of the suite name, in characters. */
    public static final int MAX_NAME_LENGTH = 100;

    /** Pattern defining safe suite identifiers matching runner rules. */
    private static final Pattern ID_PATTERN = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    /** Unique suite identifier. */
    private final String id;

    /** Human-readable suite name. */
    private final String name;

    /** Points assigned to this suite. */
    private final BigDecimal points;

    /** Test selection filter. */
    private final GradingSelect select;

    /** Resolved scoring mode. */
    private final ScoringMode scoring;

    /** Configured suite visibility mode. */
    private final SuiteVisibility visibility;

    /**
     * Creates suite with resolved scoring mode and visibility.
     *
     * @param newId unique suite identifier
     * @param newName human-readable suite name
     * @param newPoints points assigned to this suite
     * @param newSelect test selection filter
     * @param newScoring resolved scoring mode
     * @param newVisibility resolved suite visibility
     */
    public GradingSuite(final String newId, final String newName, final BigDecimal newPoints,
                        final GradingSelect newSelect, final ScoringMode newScoring,
                        final SuiteVisibility newVisibility) {
        this.id = newId;
        this.name = newName;
        this.points = newPoints;
        this.select = newSelect;
        this.scoring = newScoring;
        this.visibility = (newVisibility != null) ? newVisibility : SuiteVisibility.TESTS;
    }

    /**
     * Creates suite with resolved scoring mode enum.
     *
     * @param newId unique suite identifier
     * @param newName human-readable suite name
     * @param newPoints points assigned to this suite
     * @param newSelect test selection filter
     * @param newScoring resolved scoring mode
     */
    public GradingSuite(final String newId, final String newName, final BigDecimal newPoints,
                        final GradingSelect newSelect, final ScoringMode newScoring) {
        this(newId, newName, newPoints, newSelect, newScoring, SuiteVisibility.TESTS);
    }

    /**
     * Creates suite parsing raw scoring mode string.
     *
     * @param newId unique suite identifier
     * @param newName human-readable suite name
     * @param newPoints points assigned to this suite
     * @param newSelect test selection filter
     * @param rawScoring scoring mode name
     */
    public GradingSuite(final String newId, final String newName, final BigDecimal newPoints,
                        final GradingSelect newSelect, final String rawScoring) {
        this(newId, newName, newPoints, newSelect, parseScoringMode(rawScoring), SuiteVisibility.TESTS);
    }

    /**
     * Creates suite with integer points, resolved scoring mode and visibility.
     *
     * @param newId unique suite identifier
     * @param newName human-readable suite name
     * @param newPoints integer points assigned to this suite
     * @param newSelect test selection filter
     * @param newScoring resolved scoring mode
     * @param newVisibility resolved suite visibility
     */
    public GradingSuite(final String newId, final String newName, final int newPoints,
                        final GradingSelect newSelect, final ScoringMode newScoring,
                        final SuiteVisibility newVisibility) {
        this(newId, newName, BigDecimal.valueOf(newPoints), newSelect, newScoring, newVisibility);
    }

    /**
     * Creates suite with integer points and resolved scoring mode enum.
     *
     * @param newId unique suite identifier
     * @param newName human-readable suite name
     * @param newPoints integer points assigned to this suite
     * @param newSelect test selection filter
     * @param newScoring resolved scoring mode
     */
    public GradingSuite(final String newId, final String newName, final int newPoints,
                        final GradingSelect newSelect, final ScoringMode newScoring) {
        this(newId, newName, BigDecimal.valueOf(newPoints), newSelect, newScoring, SuiteVisibility.TESTS);
    }

    /**
     * Creates suite with integer points and raw scoring mode string.
     *
     * @param newId unique suite identifier
     * @param newName human-readable suite name
     * @param newPoints integer points assigned to this suite
     * @param newSelect test selection filter
     * @param rawScoring scoring mode name
     */
    public GradingSuite(final String newId, final String newName, final int newPoints,
                        final GradingSelect newSelect, final String rawScoring) {
        this(newId, newName, BigDecimal.valueOf(newPoints), newSelect, parseScoringMode(rawScoring), SuiteVisibility.TESTS);
    }

    /**
     * Default constructor for empty suite.
     */
    public GradingSuite() {
        this(null, null, (BigDecimal) null, null, (ScoringMode) null, SuiteVisibility.TESTS);
    }

    private static ScoringMode parseScoringMode(final String rawScoring) {
        if (rawScoring == null || !ScoringMode.isValid(rawScoring)) {
            return null;
        }
        return ScoringMode.fromValue(rawScoring);
    }

    /**
     * Validates this suite's fields, including the maximum length of its name.
     *
     * @param index zero-based index of the suite in the configuration
     * @throws GradingParseException if suite definition is invalid
     */
    public void validate(final int index) {
        validate(index, true);
    }

    /**
     * Validates this suite's fields.
     *
     * @param index zero-based index of the suite in the configuration
     * @param enforceNameLimit false for a stored configuration, which was saved before the name had a cap
     * @throws GradingParseException if suite definition is invalid
     */
    public void validate(final int index, final boolean enforceNameLimit) {
        if (id == null || id.isBlank()) {
            throw new InvalidGradingConfigurationException(null, "id",
                    "field 'id' is required in the suite at index " + index);
        }
        if (id.length() > MAX_ID_LENGTH || !isValidIdFormat(id)) {
            throw new InvalidGradingConfigurationException(id, "id",
                    "invalid identifier: field 'id' with value '" + id
                            + "' must be between 1 and " + MAX_ID_LENGTH
                            + " characters long, start with a letter or digit and not end with a dot"
                            + " and contain only alphanumeric characters, '.', '_' or '-'");
        }
        final String suiteLabel = (name != null && !name.isBlank()) ? id + " ('" + boundedName(name) + "')" : id;
        final String inSuite = " in suite '" + suiteLabel + "'";
        if (name == null || name.isBlank()) {
            throw new InvalidGradingConfigurationException(id, "name",
                    "field 'name' is required" + inSuite);
        }
        if (enforceNameLimit && name.codePointCount(0, name.length()) > MAX_NAME_LENGTH) {
            throw new InvalidGradingConfigurationException(id, "name",
                    "field 'name' is longer than " + MAX_NAME_LENGTH + " characters" + inSuite);
        }
        if (points == null || points.compareTo(BigDecimal.ZERO) <= 0) {
            throw new InvalidGradingConfigurationException(id, "points",
                    "invalid points: field 'points'" + inSuite + " must be greater than 0");
        }
        if (select == null) {
            throw new InvalidGradingConfigurationException(id, "select",
                    "suite without selection: field 'select'" + inSuite + " is required");
        }
        select.validate(id, boundedName(name));
        if (scoring == null) {
            throw new InvalidGradingConfigurationException(id, "scoring",
                    "unknown model: field 'scoring' is required" + inSuite
                            + ". Allowed: proportional, all_or_nothing");
        }
    }

    /**
     * @param candidate a trimmed, non-blank suite id
     * @return whether it follows the id pattern and does not end with a dot
     */
    static boolean isValidIdFormat(final String candidate) {
        return ID_PATTERN.matcher(candidate).matches() && !candidate.endsWith(".");
    }

    /**
     * @return unique suite identifier
     */
    public String getId() {
        return id;
    }

    /**
     * @return human-readable suite name
     */
    public String getName() {
        return name;
    }

    /**
     * @return points assigned to this suite
     */
    public BigDecimal getPoints() {
        return points;
    }

    /**
     * @return test selection filter
     */
    public GradingSelect getSelect() {
        return select;
    }

    /**
     * @return resolved scoring mode
     */
    public ScoringMode getScoring() {
        return scoring;
    }

    /**
     * @return resolved scoring mode
     */
    public ScoringMode getScoringMode() {
        return scoring;
    }

    /**
     * @return configured suite visibility mode
     */
    public SuiteVisibility getVisibility() {
        return visibility;
    }

    @Override
    public boolean equals(final Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        final GradingSuite that = (GradingSuite) o;
        // Note: Objects.equals checks scale (e.g. 100 != 100.00). Use compareTo() == 0 when numerical equality is needed.
        return Objects.equals(id, that.id)
                && Objects.equals(name, that.name)
                && Objects.equals(points, that.points)
                && Objects.equals(select, that.select)
                && scoring == that.scoring
                && visibility == that.visibility;
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, name, points, select, scoring, visibility);
    }

    @Override
    public String toString() {
        return "GradingSuite{"
                + "id='" + id + '\''
                + ", name='" + name + '\''
                + ", points=" + points
                + ", select=" + select
                + ", scoring=" + scoring
                + ", visibility=" + visibility
                + '}';
    }

    /**
     * Cuts a name to {@link #MAX_NAME_LENGTH} code points so an error message never echoes a huge one.
     *
     * @param rawName the name as written, may be null
     * @return the name, followed by an ellipsis when it was cut
     */
    public static String boundedName(final String rawName) {
        if (rawName == null || rawName.codePointCount(0, rawName.length()) <= MAX_NAME_LENGTH) {
            return rawName;
        }
        return rawName.substring(0, rawName.offsetByCodePoints(0, MAX_NAME_LENGTH)) + "...";
    }
}
