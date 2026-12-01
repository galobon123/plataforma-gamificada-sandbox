package ar.edu.utn.frc.tup.p4.agent.run;

import java.util.List;
import java.util.function.Predicate;

/**
 * The language of the hidden tests: which files of the tests repository reach the runner. Anything else, like
 * {@code grading.yml}, would be readable by student code, so it never goes in.
 */
public enum TestLanguage {

    /**
     * Java sources, for the Java runners; the reference solution of the teacher never enters the bundle, because the
     * runner compiles every {@code .java} it finds and it would clash with the classes of the student.
     */
    JAVA(TestLanguage::outsideReference, ".java"),
    /** Node sources and hidden tests for the Vitest runner. */
    JAVASCRIPT(TestLanguage::outsideReference, ".js", ".mjs", ".cjs", ".ts", ".mts", ".cts"),
    /** Private MSTest project only; reference solutions never enter the bundle. */
    CSHARP(TestLanguage::insidePrivateProject, ".cs", ".csproj", ".json", ".resx", ".txt");

    /** The folder of the tests path that holds the private MSTest project. */
    private static final String PRIVATE_PROJECT = "hidden/";
    /** Build output inside the private project, never test sources. */
    private static final List<String> BUILD_FOLDERS = List.of("/bin/", "/obj/", "/TestResults/");

    /** Where in the tests path a file may be, whatever its extension. */
    private final Predicate<String> scope;
    /** Extensions of the files that are kept, with the dot. */
    private final List<String> extensions;

    TestLanguage(Predicate<String> where, String... suffixes) {
        this.scope = where;
        this.extensions = List.of(suffixes);
    }

    /**
     * Tells whether a file of the tests repository is kept.
     *
     * @param name path of the file, relative to the tests path
     * @return true if it is inside the scope of this language and has one of its extensions
     */
    public boolean keeps(String name) {
        return scope.test(name) && extensions.stream().anyMatch(name::endsWith);
    }

    private static boolean insidePrivateProject(String name) {
        return name.startsWith(PRIVATE_PROJECT) && BUILD_FOLDERS.stream().noneMatch(name::contains);
    }

    private static boolean outsideReference(String name) {
        return !name.startsWith("reference/");
    }
}
