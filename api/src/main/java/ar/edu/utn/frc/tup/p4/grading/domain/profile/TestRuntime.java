package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import ar.edu.utn.frc.tup.p4.grading.domain.config.SelectorSyntax;
import ar.edu.utn.frc.tup.p4.grading.domain.manifest.RunnerKind;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The test runtimes of the catalog, one per test framework: the selector formats of its profiles, the syntax the names
 * of their grading.yml are checked with and the kind their manifests carry. A language is added with a constant here,
 * after its formats in {@link CardSelector}, its {@link SelectorSyntax} and its {@link RunnerKind}.
 */
public enum TestRuntime {

    /** JUnit on the Java runner: the runtime of a profile that has none of the kind formats of another one. */
    JUNIT("java", CardSelector.JAVA_BINARY_NAME, CardSelector.JAVA_IDENTIFIER, Set.of(),
            SelectorSyntax.JAVA, RunnerKind.JUNIT),
    /** Vitest behind the layer 1 supervisor, chosen by a test file selector; a test name alone does not choose it. */
    VITEST("vitest", CardSelector.VITEST_TEST_FILE, CardSelector.VITEST_TEST_NAME,
            Set.of(CardSelector.VITEST_TEST_FILE), SelectorSyntax.VITEST, RunnerKind.VITEST),
    /** MSTest on .NET behind the layer 1 supervisor, chosen by either of its formats. */
    DOTNET("dotnet", CardSelector.DOTNET_TYPE_NAME, CardSelector.DOTNET_METHOD_NAME,
            Set.of(CardSelector.DOTNET_TYPE_NAME, CardSelector.DOTNET_METHOD_NAME), SelectorSyntax.DOTNET,
            RunnerKind.DOTNET);

    /** Prefix of the formats of this runtime, before the first {@code -}. */
    private final String selectorFamily;

    /** Format of a {@code classes} selector. */
    private final String classesFormat;

    /** Format of a {@code methods} selector. */
    private final String methodsFormat;

    /** Formats whose presence in a profile makes it run with this runtime. */
    private final Set<String> choosingFormats;

    /** How the names of a grading.yml of this runtime are written; its name is frozen in the job snapshot. */
    private final SelectorSyntax selectorSyntax;

    /** The kind the manifest of a job of this runtime carries. */
    private final RunnerKind runnerKind;

    TestRuntime(final String family, final String classes, final String methods, final Set<String> choosing,
                final SelectorSyntax syntax, final RunnerKind kind) {
        this.selectorFamily = family;
        this.classesFormat = classes;
        this.methodsFormat = methods;
        this.choosingFormats = choosing;
        this.selectorSyntax = syntax;
        this.runnerKind = kind;
    }

    /**
     * @return the prefix of the formats of this runtime, like {@code java}
     */
    public String family() {
        return selectorFamily;
    }

    /**
     * @return the formats of this runtime: the one of {@code classes}, then the one of {@code methods}
     */
    public List<String> formats() {
        return List.of(classesFormat, methodsFormat);
    }

    /**
     * @return the formats that make a profile run with this runtime; empty for the default one
     */
    public Set<String> kindFormats() {
        return choosingFormats;
    }

    /**
     * @return how the names of a grading.yml of this runtime are written
     */
    public SelectorSyntax syntax() {
        return selectorSyntax;
    }

    /**
     * @return the kind the manifest of a job of this runtime carries
     */
    public RunnerKind kind() {
        return runnerKind;
    }

    /**
     * The runtime of a profile, from the formats of its selectors. A valid profile has formats of one family only, so
     * at most one runtime matches.
     *
     * @param formats the formats of every selector of the profile
     * @return the first runtime one of whose kind formats is present, {@link #JUNIT} when none is
     */
    public static TestRuntime of(final Collection<String> formats) {
        return Arrays.stream(values())
                .filter(runtime -> runtime.choosingFormats.stream().anyMatch(formats::contains))
                .findFirst()
                .orElse(JUNIT);
    }

    /**
     * The runtime a job froze, from the name of its {@link SelectorSyntax} in the snapshot.
     *
     * @param syntaxName the frozen name; null in a snapshot taken before it was recorded
     * @return the runtime with that syntax, {@link #JUNIT} for null or a name of no runtime
     */
    public static TestRuntime fromSnapshot(final String syntaxName) {
        return Arrays.stream(values())
                .filter(runtime -> runtime.selectorSyntax.name().equals(syntaxName))
                .findFirst()
                .orElse(JUNIT);
    }

    /**
     * @return every selector format of every runtime, in declaration order
     */
    public static Set<String> selectorFormats() {
        final Set<String> formats = Arrays.stream(values())
                .flatMap(runtime -> runtime.formats().stream())
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return Collections.unmodifiableSet(formats);
    }

    /**
     * @return the families for messages, like {@code java-*, vitest-* or dotnet-*}
     */
    public static String familyList() {
        final List<String> families = Arrays.stream(values()).map(runtime -> runtime.selectorFamily + "-*").toList();
        final int last = families.size() - 1;
        return last == 0 ? families.get(0)
                : String.join(", ", families.subList(0, last)) + " or " + families.get(last);
    }
}
