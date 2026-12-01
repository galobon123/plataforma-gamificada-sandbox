package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Tracks registered whole classes and specific methods for suites.
 */
final class SuiteTestRegistry {

    /** Prefix for local conflicts within the same suite. */
    private static final String CONFLICTO_LOCAL = "local conflict";

    /** Prefix for cross-suite test overlap conflicts. */
    private static final String TEST_EN_DOS_SUITES = "test in two suites";

    /** Map of class name to suite selecting the whole class. */
    private final Map<String, GradingSuite> wholeClassSuites;

    /** Map of method key to suite selecting the specific method. */
    private final Map<String, GradingSuite> methodSuites;

    /**
     * @param initialCapacity initial capacity for internal maps
     */
    SuiteTestRegistry(final int initialCapacity) {
        this.wholeClassSuites = new HashMap<>(initialCapacity);
        this.methodSuites = new HashMap<>(initialCapacity);
    }

    void registerWholeClass(final String className, final GradingSuite suite) {
        checkWholeClassAgainstWholeClasses(className, suite);
        checkWholeClassAgainstMethods(className, suite);
        wholeClassSuites.put(className, suite);
    }

    void registerMethod(final String className, final String method,
                        final GradingSuite suite) {
        checkMethodAgainstWholeClasses(className, suite);
        final String methodKey = className + "#" + method;
        final GradingSuite prevSuite = methodSuites.get(methodKey);
        if (prevSuite != null) {
            final String prefix = Objects.equals(prevSuite, suite)
                    ? CONFLICTO_LOCAL : TEST_EN_DOS_SUITES;
            throw new InvalidGradingConfigurationException(suite.getId(), "select.methods",
                    prefix + ": field 'select.methods' in suite '" + suiteLabel(suite)
                    + "': method '" + method + "' of class '" + className
                    + "' was already selected in suite '" + suiteLabel(prevSuite) + "'");
        }
        methodSuites.put(methodKey, suite);
    }

    private void checkWholeClassAgainstWholeClasses(final String className,
                                                   final GradingSuite suite) {
        final GradingSuite prevWhole = wholeClassSuites.get(className);
        if (prevWhole != null) {
            final String prefix = Objects.equals(prevWhole, suite)
                    ? CONFLICTO_LOCAL : TEST_EN_DOS_SUITES;
            throw new InvalidGradingConfigurationException(suite.getId(), "select.classes",
                    prefix + ": field 'select.classes' in suite '" + suiteLabel(suite)
                    + "': class '" + className + "' was already selected in suite '"
                    + suiteLabel(prevWhole) + "'");
        }
        for (final Map.Entry<String, GradingSuite> entry : wholeClassSuites.entrySet()) {
            final String prevClass = entry.getKey();
            if (isNestedOverlap(prevClass, className)) {
                final String prefix = Objects.equals(entry.getValue(), suite)
                        ? CONFLICTO_LOCAL : TEST_EN_DOS_SUITES;
                throw new InvalidGradingConfigurationException(suite.getId(), "select.classes",
                        prefix + ": field 'select.classes' in suite '" + suiteLabel(suite)
                        + "': class '" + className + "' conflicts with class '"
                        + prevClass + "' already selected in suite '"
                        + suiteLabel(entry.getValue()) + "'");
            }
        }
    }

    private void checkWholeClassAgainstMethods(final String className,
                                              final GradingSuite suite) {
        for (final Map.Entry<String, GradingSuite> entry : methodSuites.entrySet()) {
            final String methodKey = entry.getKey();
            if (methodKey.startsWith(className + "#") || methodKey.startsWith(className + "$")) {
                final String prefix = Objects.equals(entry.getValue(), suite)
                        ? CONFLICTO_LOCAL : TEST_EN_DOS_SUITES;
                throw new InvalidGradingConfigurationException(suite.getId(), "select.classes",
                        prefix + ": field 'select.classes' in suite '" + suiteLabel(suite)
                        + "': whole class '" + className
                        + "' conflicts with a method already selected in suite '"
                        + suiteLabel(entry.getValue()) + "'");
            }
        }
    }

    private void checkMethodAgainstWholeClasses(final String className,
                                                final GradingSuite suite) {
        final GradingSuite exact = wholeClassSuites.get(className);
        if (exact != null) {
            final String prefix = Objects.equals(exact, suite)
                    ? CONFLICTO_LOCAL : TEST_EN_DOS_SUITES;
            throw new InvalidGradingConfigurationException(suite.getId(), "select.methods",
                    prefix + ": field 'select.methods' in suite '" + suiteLabel(suite)
                    + "': method in class '" + className
                    + "' is already covered by the whole class in suite '"
                    + suiteLabel(exact) + "'");
        }
        for (final Map.Entry<String, GradingSuite> entry : wholeClassSuites.entrySet()) {
            if (className.startsWith(entry.getKey() + "$")) {
                final String prefix = Objects.equals(entry.getValue(), suite)
                        ? CONFLICTO_LOCAL : TEST_EN_DOS_SUITES;
                throw new InvalidGradingConfigurationException(suite.getId(), "select.methods",
                        prefix + ": field 'select.methods' in suite '" + suiteLabel(suite)
                        + "': method in class '" + className
                        + "' is already covered by the whole class in suite '"
                        + suiteLabel(entry.getValue()) + "'");
            }
        }
    }

    private static boolean isNestedOverlap(final String classA, final String classB) {
        return classA.startsWith(classB + "$") || classB.startsWith(classA + "$");
    }

    private static String suiteLabel(final GradingSuite suite) {
        if (suite == null) {
            return "desconocida";
        }
        final String name = suite.getName();
        return (name != null && !name.isBlank())
                ? suite.getId() + " ('" + name + "')"
                : suite.getId();
    }
}
