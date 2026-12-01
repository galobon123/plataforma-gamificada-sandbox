package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import javax.lang.model.SourceVersion;

/**
 * Immutable test selection configuration in a grading suite.
 *
 * <p>When {@code methods} is {@code null} or empty, all test methods of the selected
 * classes are executed (whole-class selection, key omitted in the runner manifest).
 */
public final class GradingSelect {

    /** Maximum allowed characters in a class or method name. */
    public static final int MAX_NAME_LENGTH = 256;

    /** Maximum allowed classes in a single suite. */
    public static final int MAX_CLASSES_PER_SUITE = 100;

    /** Maximum allowed methods in a single suite. */
    public static final int MAX_METHODS_PER_SUITE = 100;

    /** A Vitest test file by name: it is the file the image runs as a suite. */
    private static final Pattern VITEST_TEST_FILE = Pattern.compile(".+\\.(?:test|spec)\\.(?:js|mjs|cjs|ts|mts|cts)");

    /** Separates the {@code describe} blocks from the {@code it} in the name of a test of Vitest. */
    private static final String VITEST_NAME_SEPARATOR = " > ";

    /** Field name for classes selection. */
    private static final String FIELD_CLASSES = "select.classes";

    /** Field name for methods selection. */
    private static final String FIELD_METHODS = "select.methods";

    /** Test classes to include. */
    private final List<String> classes;

    /** Optional test methods to include. */
    private final List<String> methods;

    /** How the names are written: it decides what is valid and is not part of the selection. */
    private final SelectorSyntax syntax;

    /**
     * Default constructor for empty selection.
     */
    public GradingSelect() {
        this(List.of(), null);
    }

    /**
     * @param newClasses test classes to include
     */
    public GradingSelect(final List<String> newClasses) {
        this(newClasses, null);
    }

    /**
     * @param newClasses test classes to include
     * @param newMethods optional test methods to include
     */
    public GradingSelect(final List<String> newClasses, final List<String> newMethods) {
        this(newClasses, newMethods, SelectorSyntax.JAVA);
    }

    /**
     * @param newClasses test classes to include
     * @param newMethods optional test methods to include
     * @param selectorSyntax how the names are written
     */
    public GradingSelect(final List<String> newClasses, final List<String> newMethods,
                         final SelectorSyntax selectorSyntax) {
        this.classes = newClasses != null ? List.copyOf(newClasses) : List.of();
        this.methods = copyMethods(newMethods);
        this.syntax = selectorSyntax;
    }

    @SuppressWarnings("PMD.ReturnEmptyCollectionRatherThanNull")
    private static List<String> copyMethods(final List<String> newMethods) {
        if (newMethods == null) {
            return null;
        }
        return List.copyOf(newMethods);
    }

    /**
     * @param suiteId the suite identifier
     * @throws GradingParseException if selection is invalid
     */
    public void validate(final String suiteId) {
        validate(suiteId, null);
    }

    /**
     * @param suiteId the suite identifier
     * @param suiteName the human-readable suite name
     * @throws GradingParseException if selection is invalid
     */
    public void validate(final String suiteId, final String suiteName) {
        validate(suiteId, suiteName, this.syntax);
    }

    /**
     * @param suiteId the suite identifier
     * @param suiteName the human-readable suite name
     * @param targetSyntax the selector syntax to validate against; falls back to this select's syntax if null
     * @throws GradingParseException if selection is invalid
     */
    public void validate(final String suiteId, final String suiteName, final SelectorSyntax targetSyntax) {
        final SelectorSyntax effective = targetSyntax != null ? targetSyntax : this.syntax;
        final String label = (suiteName != null && !suiteName.isBlank())
                ? suiteId + " ('" + suiteName + "')" : suiteId;
        final String inSuite = " in suite '" + label + "'";
        validateClasses(suiteId, inSuite, effective);
        validateMethods(suiteId, inSuite, effective);
        if (methods != null && !methods.isEmpty() && classes.size() != 1) {
            throw new InvalidGradingConfigurationException(suiteId, FIELD_METHODS,
                    "field 'select.methods'" + inSuite
                    + " can only be used when exactly one class is specified (found "
                    + classes.size() + ")");
        }
    }

    private void validateClasses(final String suiteId, final String inSuite, final SelectorSyntax effectiveSyntax) {
        if (classes == null || classes.isEmpty()) {
            throw new InvalidGradingConfigurationException(suiteId, FIELD_CLASSES,
                    "suite without selection: field 'select.classes'" + inSuite + " cannot be empty");
        }
        if (classes.size() > MAX_CLASSES_PER_SUITE) {
            throw new InvalidGradingConfigurationException(suiteId, FIELD_CLASSES,
                    "limit exceeded: field 'select.classes'" + inSuite
                    + " contains " + classes.size() + " classes and the maximum allowed is " + MAX_CLASSES_PER_SUITE);
        }
        final Set<String> seen = new HashSet<>();
        for (final String rawClassName : classes) {
            if (rawClassName == null || rawClassName.isBlank()) {
                throw new InvalidGradingConfigurationException(suiteId, FIELD_CLASSES,
                        "suite without selection: class in field 'select.classes'" + inSuite + " cannot be empty");
            }
            final String className = rawClassName.trim();
            if (className.length() > MAX_NAME_LENGTH || !effectiveSyntax.isValidClass(className)) {
                throw new InvalidGradingConfigurationException(suiteId, FIELD_CLASSES,
                        "invalid class name in field 'select.classes'" + inSuite
                        + ": '" + className + "' is not " + effectiveSyntax.classDescription());
            }
            if (!seen.add(className)) {
                throw new InvalidGradingConfigurationException(suiteId, FIELD_CLASSES,
                        "local conflict: field 'select.classes'" + inSuite
                        + ": class '" + className + "' duplicated in the same suite");
            }
        }
    }

    private void validateMethods(final String suiteId, final String inSuite, final SelectorSyntax effectiveSyntax) {
        if (methods == null) {
            return;
        }
        if (methods.size() > MAX_METHODS_PER_SUITE) {
            throw new InvalidGradingConfigurationException(suiteId, FIELD_METHODS,
                    "limit exceeded: field 'select.methods'" + inSuite
                    + " contains " + methods.size() + " methods and the maximum allowed is " + MAX_METHODS_PER_SUITE);
        }
        final Set<String> seen = new HashSet<>();
        for (final String rawMethodName : methods) {
            if (rawMethodName == null || rawMethodName.isBlank()) {
                throw new InvalidGradingConfigurationException(suiteId, FIELD_METHODS,
                        "suite without selection: method in field 'select.methods'" + inSuite + " cannot be empty");
            }
            final String methodName = rawMethodName.trim();
            if (methodName.length() > MAX_NAME_LENGTH || !effectiveSyntax.isValidMethod(methodName)) {
                throw new InvalidGradingConfigurationException(suiteId, FIELD_METHODS,
                        "invalid method name in field 'select.methods'" + inSuite
                        + ": '" + methodName + "' is not " + effectiveSyntax.methodDescription());
            }
            if (!seen.add(methodName)) {
                throw new InvalidGradingConfigurationException(suiteId, FIELD_METHODS,
                        "local conflict: field 'select.methods'" + inSuite
                        + ": method '" + methodName + "' duplicated in the same suite");
            }
        }
    }

    /**
     * Checks whether a class name is a valid Java binary class name.
     *
     * @param name the class name to validate
     * @return true if name is a valid binary class name
     */
    public static boolean isValidBinaryClassName(final String name) {
        if (name == null || name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            return false;
        }
        final String[] parts = name.split("\\.", -1);
        for (final String part : parts) {
            if (!isValidJavaIdentifier(part)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks whether an identifier is a valid Java identifier.
     *
     * @param name the identifier to validate
     * @return true if name is a valid Java identifier
     */
    public static boolean isValidJavaIdentifier(final String name) {
        if (name == null || name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            return false;
        }
        return Character.isJavaIdentifierStart(name.codePointAt(0))
                && !SourceVersion.isKeyword(name)
                && name.codePoints().allMatch(c -> Character.isJavaIdentifierPart(c) && !Character.isIdentifierIgnorable(c));
    }

    /**
     * Checks whether a name is a Vitest test file: a relative path of at least one segment, without empty, dot or
     * parent segments or backslashes, that ends in {@code .test} or {@code .spec} and a JavaScript extension. It is the
     * {@code class_name} of the report of Vitest.
     *
     * @param name the file to validate
     * @return true if name is a Vitest test file
     */
    public static boolean isValidVitestTestFile(final String name) {
        if (name == null || name.isEmpty() || name.length() > MAX_NAME_LENGTH
                || name.codePoints().anyMatch(c -> Character.isISOControl(c) || c == '\\')
                || !VITEST_TEST_FILE.matcher(name).matches()) {
            return false;
        }
        for (final String segment : name.split("/", -1)) {
            if (segment.isEmpty() || ".".equals(segment) || "..".equals(segment)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks whether a name is a Vitest test name: the {@code describe > it} path, with every segment not blank. It is
     * the {@code method_name} of the report of Vitest; a test outside any {@code describe} is a single segment.
     *
     * @param name the test name to validate
     * @return true if name is a Vitest test name
     */
    public static boolean isValidVitestTestName(final String name) {
        if (name == null || name.isBlank() || name.length() > MAX_NAME_LENGTH
                || name.codePoints().anyMatch(Character::isISOControl)) {
            return false;
        }
        // The name is trimmed before it is checked, so a dangling separator shows up as a lone ">" at an end.
        if (name.startsWith("> ") || name.endsWith(" >")) {
            return false;
        }
        for (final String segment : name.split(VITEST_NAME_SEPARATOR, -1)) {
            if (segment.isBlank()) {
                return false;
            }
        }
        return true;
    }

    /**
     * @return unmodifiable list of test classes
     */
    public List<String> getClasses() {
        return classes;
    }

    /**
     * @return unmodifiable list of test methods, or null if whole classes selected
     */
    @SuppressWarnings("PMD.ReturnEmptyCollectionRatherThanNull")
    public List<String> getMethods() {
        return methods;
    }

    /**
     * @return how the names are written
     */
    public SelectorSyntax getSyntax() {
        return syntax;
    }

    @Override
    public boolean equals(final Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        final GradingSelect that = (GradingSelect) o;
        return Objects.equals(classes, that.classes)
                && Objects.equals(methods, that.methods);
    }

    @Override
    public int hashCode() {
        return Objects.hash(classes, methods);
    }

    @Override
    public String toString() {
        return "GradingSelect{"
                + "classes=" + classes
                + ", methods=" + methods
                + '}';
    }
}
