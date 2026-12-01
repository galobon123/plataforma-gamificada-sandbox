package ar.edu.utn.frc.tup.p4.grading.domain.config;

/**
 * Supported scoring modes for grading suites in schema version 1.
 */
public enum ScoringMode {

    /** Proportional scoring: points * passed / total. */
    PROPORTIONAL("proportional"),

    /** All-or-nothing scoring: all passed = points, otherwise 0. */
    ALL_OR_NOTHING("all_or_nothing");

    /** The string value used in grading.yml. */
    private final String value;

    ScoringMode(final String modeValue) {
        this.value = modeValue;
    }

    /**
     * @return the string value used in YAML
     */
    public String getValue() {
        return value;
    }

    /**
     * Parses a string value into a {@link ScoringMode}.
     *
     * @param rawValue the string representation (e.g. "proportional")
     * @return the matching {@link ScoringMode}
     * @throws IllegalArgumentException if value is null or unsupported
     */
    public static ScoringMode fromValue(final String rawValue) {
        if (rawValue == null) {
            throw new IllegalArgumentException("Scoring mode must not be null");
        }
        for (final ScoringMode mode : values()) {
            if (mode.value.equals(rawValue)) {
                return mode;
            }
        }
        throw new IllegalArgumentException("Unsupported scoring mode: '" + rawValue + "'");
    }

    /**
     * Checks whether a string value is a valid scoring mode.
     *
     * <p>Enforces strict exact matching without case tolerance or trimming.
     *
     * @param rawValue the string representation to check
     * @return true if valid, false otherwise
     */
    public static boolean isValid(final String rawValue) {
        if (rawValue == null) {
            return false;
        }
        for (final ScoringMode mode : values()) {
            if (mode.value.equals(rawValue)) {
                return true;
            }
        }
        return false;
    }
}
