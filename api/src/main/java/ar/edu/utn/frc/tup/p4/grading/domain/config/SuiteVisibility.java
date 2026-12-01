package ar.edu.utn.frc.tup.p4.grading.domain.config;

/**
 * Supported visibility modes for grading suites.
 */
public enum SuiteVisibility {

    /** Exposes discovered tests, status, and score. */
    TESTS("tests"),

    /** Exposes execution status only without tests. */
    STATUS("status"),

    /** Exposes overall score without suite details. */
    SCORE("score");

    /** The string value used in grading.yml. */
    private final String value;

    SuiteVisibility(final String visibilityValue) {
        this.value = visibilityValue;
    }

    /**
     * @return the string value used in YAML
     */
    public String getValue() {
        return value;
    }

    /**
     * Parses a string value into a {@link SuiteVisibility}.
     *
     * @param rawValue the string representation (e.g. "tests")
     * @return the matching {@link SuiteVisibility}
     * @throws IllegalArgumentException if value is null or unsupported
     */
    public static SuiteVisibility fromValue(final String rawValue) {
        if (rawValue == null) {
            throw new IllegalArgumentException("Suite visibility must not be null");
        }
        for (final SuiteVisibility visibility : values()) {
            if (visibility.value.equals(rawValue)) {
                return visibility;
            }
        }
        throw new IllegalArgumentException("Unsupported suite visibility: '" + rawValue + "'");
    }

    /**
     * Checks whether a string value is a valid suite visibility.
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
        for (final SuiteVisibility visibility : values()) {
            if (visibility.value.equals(rawValue)) {
                return true;
            }
        }
        return false;
    }
}
