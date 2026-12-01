package ar.edu.utn.frc.tup.p4.grading.domain.config;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Validates that tests (classes or methods) do not overlap across suites.
 */
public final class GradingOverlapValidator {

    /** Prefix for local conflicts within the same suite. */
    private static final String CONFLICTO_LOCAL = "local conflict";

    private GradingOverlapValidator() {
        // Utility class.
    }

    /**
     * @param suites list of grading suites to check for overlaps
     * @throws GradingParseException if any test is duplicated or overlaps
     */
    public static void validate(final List<GradingSuite> suites) {
        if (suites == null) {
            return;
        }
        final SuiteTestRegistry registry = new SuiteTestRegistry(suites.size());
        for (final GradingSuite suite : suites) {
            registerSuiteTests(suite, registry);
        }
    }

    private static void registerSuiteTests(final GradingSuite suite,
                                           final SuiteTestRegistry registry) {
        if (suite == null) {
            return;
        }
        final GradingSelect select = suite.getSelect();
        if (select == null || select.getClasses() == null) {
            return;
        }
        for (final String className : select.getClasses()) {
            registerSuiteClass(className, suite, registry);
        }
    }

    private static void registerSuiteClass(final String className,
                                           final GradingSuite suite,
                                           final SuiteTestRegistry registry) {
        if (className == null || className.isBlank()) {
            return;
        }
        final List<String> methods = suite.getSelect().getMethods();
        final String normalized = className.trim();
        if (methods == null || methods.isEmpty()) {
            registry.registerWholeClass(normalized, suite);
        } else {
            processSpecificMethods(normalized, methods, suite, registry);
        }
    }

    private static void processSpecificMethods(final String className,
                                               final List<String> methods,
                                               final GradingSuite suite,
                                               final SuiteTestRegistry registry) {
        final Set<String> localMethods = new HashSet<>();
        for (final String method : methods) {
            if (method == null || method.isBlank()) {
                continue;
            }
            final String normalizedMethod = method.trim();
            if (!localMethods.add(normalizedMethod)) {
                throw new InvalidGradingConfigurationException(suite.getId(), "select.methods",
                        CONFLICTO_LOCAL + ": field 'select.methods' in suite '" + suiteLabel(suite)
                        + "': method '" + normalizedMethod + "' duplicated in the same suite");
            }
            registry.registerMethod(className, normalizedMethod, suite);
        }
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
