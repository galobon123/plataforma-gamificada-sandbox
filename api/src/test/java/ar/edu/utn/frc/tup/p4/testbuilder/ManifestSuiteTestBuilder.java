package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.grading.domain.manifest.ManifestSuite;

import java.util.ArrayList;
import java.util.List;

/**
 * Fluent builder for creating {@link ManifestSuite} runner-shaped suites.
 */
public final class ManifestSuiteTestBuilder {

    /** Default suite id. */
    private static final String DEFAULT_ID = "suite-default";

    /** Default test class. */
    private static final String DEFAULT_CLASS = "ar.edu.utn.frc.tup.p4.DefaultTest";

    /** Default timeout in seconds. */
    private static final int DEFAULT_TIMEOUT_SECONDS = 60;

    private String id = DEFAULT_ID;
    private final List<String> classes = new ArrayList<>();
    private List<String> methods;
    private int timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;

    private ManifestSuiteTestBuilder() {
        classes.add(DEFAULT_CLASS);
    }

    /**
     * Entrypoint for builder with a single class default.
     * @return a new builder
     */
    public static ManifestSuiteTestBuilder aManifestSuite() {
        return new ManifestSuiteTestBuilder();
    }

    /**
     * Overrides suite id.
     * @param suiteId suite identifier
     * @return this builder
     */
    public ManifestSuiteTestBuilder withId(final String suiteId) {
        this.id = suiteId;
        return this;
    }

    /**
     * Replaces the test classes list.
     * @param testClasses test classes
     * @return this builder
     */
    public ManifestSuiteTestBuilder withClasses(final List<String> testClasses) {
        this.classes.clear();
        this.classes.addAll(testClasses);
        return this;
    }

    /**
     * Adds a test class to the suite.
     * @param testClass class name
     * @return this builder
     */
    public ManifestSuiteTestBuilder addClass(final String testClass) {
        this.classes.add(testClass);
        return this;
    }

    /**
     * Sets specific method names to execute.
     * @param methodNames method names list
     * @return this builder
     */
    public ManifestSuiteTestBuilder withMethods(final List<String> methodNames) {
        this.methods = methodNames == null ? null : new ArrayList<>(methodNames);
        return this;
    }

    /**
     * Overrides timeout in seconds.
     * @param seconds timeout seconds
     * @return this builder
     */
    public ManifestSuiteTestBuilder withTimeoutSeconds(final int seconds) {
        this.timeoutSeconds = seconds;
        return this;
    }

    /**
     * Builds the validated {@link ManifestSuite}.
     * @return configured manifest suite
     */
    public ManifestSuite build() {
        return new ManifestSuite(id, List.copyOf(classes), methods == null ? null : List.copyOf(methods), timeoutSeconds);
    }
}
