package ar.edu.utn.frc.tup.p4.grading.domain.manifest;

import java.util.List;
import java.util.regex.Pattern;

/**
 * One suite in the runner's shape (spec §3, M3). {@code name}, {@code points} and {@code scoring}
 * never leave the server.
 *
 * @param id suite id from grading.yml
 * @param classes test classes, at least one
 * @param methods test methods, or null when the whole classes run
 * @param timeoutSeconds per-suite timeout, 1..3600
 * @param componentId component the suite belongs to in a composition manifest, null in a v1 manifest
 */
public record ManifestSuite(String id, List<String> classes, List<String> methods, int timeoutSeconds,
                            String componentId) {

    /** Largest per-suite timeout the runner accepts. */
    public static final int MAX_TIMEOUT_SECONDS = 3600;

    /** Most classes one suite may carry. */
    public static final int MAX_CLASSES = 100;

    /** Most methods one suite may carry. */
    public static final int MAX_METHODS = 100;

    /** Suite id rule of the runner contract (doc 10, section 4); the trailing-dot rule is checked apart. */
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");

    /**
     * A suite outside any composition, exactly the v1 shape.
     *
     * @param suiteId suite id from grading.yml
     * @param suiteClasses test classes, at least one
     * @param suiteMethods test methods, or null when the whole classes run
     * @param suiteTimeout per-suite timeout, 1..3600
     */
    public ManifestSuite(final String suiteId, final List<String> suiteClasses, final List<String> suiteMethods,
                         final int suiteTimeout) {
        this(suiteId, suiteClasses, suiteMethods, suiteTimeout, null);
    }

    /**
     * Validates the suite and copies the lists. The component id is checked by the manifest, which owns the
     * composition plan.
     */
    public ManifestSuite {
        if (id == null || !ID.matcher(id).matches() || id.endsWith(".")) {
            throw new IllegalArgumentException("suites[].id must match " + ID.pattern()
                    + " and not end in '.', got '" + id + "'");
        }
        if (classes == null || classes.isEmpty()) {
            throw new IllegalArgumentException("suites[].classes must not be empty in suite '" + id + "'");
        }
        if (classes.size() > MAX_CLASSES) {
            throw new IllegalArgumentException("suites[].classes must hold 1.." + MAX_CLASSES
                    + " entries, got " + classes.size() + " in suite '" + id + "'");
        }
        classes = List.copyOf(classes);
        if (methods != null) {
            if (methods.isEmpty() || classes.size() != 1) {
                throw new IllegalArgumentException(
                        "suites[].methods needs exactly one class and at least one method in suite '" + id + "'");
            }
            if (methods.size() > MAX_METHODS) {
                throw new IllegalArgumentException("suites[].methods must hold 1.." + MAX_METHODS
                        + " entries, got " + methods.size() + " in suite '" + id + "'");
            }
            methods = List.copyOf(methods);
        }
        if (timeoutSeconds < 1 || timeoutSeconds > MAX_TIMEOUT_SECONDS) {
            throw new IllegalArgumentException("suites[].timeout_seconds must be within 1.."
                    + MAX_TIMEOUT_SECONDS + ", got " + timeoutSeconds + " in suite '" + id + "'");
        }
    }
}
