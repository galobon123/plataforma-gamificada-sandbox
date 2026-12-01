package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.TestRuntime;
import java.util.Arrays;
import java.util.function.Predicate;

/**
 * How the names under {@code select.classes} and {@code select.methods} of a grading.yml are written, which depends on
 * the test framework of the profile: a Java profile names binary class names and method identifiers, a Vitest profile
 * names test files and {@code describe > it} paths (the {@code class_name} and {@code method_name} of its report).
 */
public enum SelectorSyntax {

    /** JUnit: binary class names and Java identifiers. */
    JAVA(GradingSelect::isValidBinaryClassName, GradingSelect::isValidJavaIdentifier,
            "a valid Java binary name", "a valid Java identifier"),
    /** MSTest: simple namespace-qualified types and method identifiers. */
    DOTNET(GradingSelect::isValidBinaryClassName, GradingSelect::isValidJavaIdentifier,
            "a namespace-qualified MSTest type", "a simple MSTest method name"),
    /** Vitest: test files and {@code describe > it} names. */
    VITEST(GradingSelect::isValidVitestTestFile, GradingSelect::isValidVitestTestName,
            "a valid Vitest test file", "a valid Vitest test name (describe > it)"),
    /**
     * What the syntax of any {@link TestRuntime} accepts. For a grading.yml that was validated against its profile when
     * it was stored and is read again without the catalog.
     */
    ANY(name -> acceptedByAnyRuntime(syntax -> syntax.isValidClass(name)),
            name -> acceptedByAnyRuntime(syntax -> syntax.isValidMethod(name)),
            "a valid class name or test file", "a valid method identifier or test name");

    /** Rule of a name under {@code select.classes}. */
    private final Predicate<String> classRule;

    /** Rule of a name under {@code select.methods}. */
    private final Predicate<String> methodRule;

    /** What a valid class name is, for messages. */
    private final String classExpectation;

    /** What a valid method name is, for messages. */
    private final String methodExpectation;

    SelectorSyntax(final Predicate<String> classes, final Predicate<String> methods, final String classText,
                   final String methodText) {
        this.classRule = classes;
        this.methodRule = methods;
        this.classExpectation = classText;
        this.methodExpectation = methodText;
    }

    /**
     * @param profile the profile the grading.yml names; may be null when it names none
     * @return the syntax of the runtime of the profile ({@link GradingProfile#runtime()}), {@link #JAVA} without one
     */
    public static SelectorSyntax of(final GradingProfile profile) {
        return profile == null ? TestRuntime.JUNIT.syntax() : profile.runtime().syntax();
    }

    // The runtimes never use ANY, so this does not recurse.
    private static boolean acceptedByAnyRuntime(final Predicate<SelectorSyntax> rule) {
        return Arrays.stream(TestRuntime.values()).map(TestRuntime::syntax).anyMatch(rule);
    }

    /**
     * @param name a trimmed name under {@code select.classes}
     * @return whether it is written as this syntax asks
     */
    public boolean isValidClass(final String name) {
        return classRule.test(name);
    }

    /**
     * @param name a trimmed name under {@code select.methods}
     * @return whether it is written as this syntax asks
     */
    public boolean isValidMethod(final String name) {
        return methodRule.test(name);
    }

    /**
     * @return what a valid class name is, for messages
     */
    public String classDescription() {
        return classExpectation;
    }

    /**
     * @return what a valid method name is, for messages
     */
    public String methodDescription() {
        return methodExpectation;
    }
}
