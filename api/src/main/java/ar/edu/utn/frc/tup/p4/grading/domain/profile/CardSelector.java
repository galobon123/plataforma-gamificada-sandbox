package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import java.util.Set;

/** Selector rule for a card type in the profile catalog.
 * @param field field name ('classes' or 'methods')
 * @param label human-readable label
 * @param format validation rule, one of {@link #ALLOWED_FORMATS}
 * @param min minimum items
 * @param max maximum items */
public record CardSelector(String field, String label, String format, int min, int max) {

    /** Minimum cardinality allowed for a selector. */
    public static final int MIN_CARDINALITY = 1;

    /** Maximum cardinality allowed for a selector. */
    public static final int MAX_CARDINALITY = 100;

    /** Supported selector field names. */
    public static final Set<String> ALLOWED_FIELDS = Set.of("classes", "methods");

    /** Format of a Java class selector: a binary class name. */
    public static final String JAVA_BINARY_NAME = "java-binary-name";

    /** Format of a Java method selector: an identifier. */
    public static final String JAVA_IDENTIFIER = "java-identifier";

    /** Format of a Vitest class selector: the test file (the {@code class_name} of its report). */
    public static final String VITEST_TEST_FILE = "vitest-test-file";

    /** Format of a Vitest method selector: the {@code describe > it} name (the {@code method_name} of its report). */
    public static final String VITEST_TEST_NAME = "vitest-test-name";

    /** Fully qualified non-generic MSTest type name. */
    public static final String DOTNET_TYPE_NAME = "dotnet-type-name";
    /** Simple MSTest method name. */
    public static final String DOTNET_METHOD_NAME = "dotnet-method-name";

    /** Supported syntax format validation rules: the formats of every {@link TestRuntime}. */
    public static final Set<String> ALLOWED_FORMATS = TestRuntime.selectorFormats();

    /** Public profile field containing card definitions. */
    private static final String PROFILE_FIELD = "card_types";

    /**
     * Compact constructor validating selector invariants.
     */
    public CardSelector {
        if (field == null || !ALLOWED_FIELDS.contains(field)) {
            throw new ProfileInvariantException(PROFILE_FIELD,
                    "field must be one of " + ALLOWED_FIELDS + ", got: " + field);
        }
        if (label == null || label.isBlank()) {
            throw new ProfileInvariantException(PROFILE_FIELD, "label must not be blank");
        }
        if (format == null || !ALLOWED_FORMATS.contains(format)) {
            throw new ProfileInvariantException(PROFILE_FIELD,
                    "format must be one of " + ALLOWED_FORMATS + ", got: " + format);
        }
        if (min < MIN_CARDINALITY) {
            throw new ProfileInvariantException(PROFILE_FIELD, "min must be at least 1, got: " + min);
        }
        if (max < min) {
            throw new ProfileInvariantException(PROFILE_FIELD,
                    "max must be greater than or equal to min (" + min + "), got: " + max);
        }
        if (max > MAX_CARDINALITY) {
            throw new ProfileInvariantException(PROFILE_FIELD,
                    "max must be at most " + MAX_CARDINALITY + ", got: " + max);
        }
    }
}
