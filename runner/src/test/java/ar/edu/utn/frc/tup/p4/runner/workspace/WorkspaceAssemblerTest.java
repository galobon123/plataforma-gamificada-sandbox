package ar.edu.utn.frc.tup.p4.runner.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * End to end: the working directory the runner compiles and the guarantees about the hidden tests that go with it
 * (CA3 of HU-4.3: the hidden test overrides the student's file, and its sources are gone when the student runs).
 */
class WorkspaceAssemblerTest {

    private static final TarLimits LIMITS = new TarLimits(100, 10_000, 100_000, 256, 10);

    private final WorkspaceAssembler assembler = new WorkspaceAssembler(new TarExtractor(LIMITS));

    private static Path write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    @Test
    void theWorkingDirectoryHasTheStudentCodeAndTheHiddenTests(@TempDir Path base) throws IOException {
        Path student = Files.createDirectory(base.resolve("student"));
        write(student.resolve("src/main/java/fixture/Calculator.java"), "class Calculator {}");
        var hidden = new TarBuilder().file("src/test/java/fixture/AddTest.java", "class AddTest {}").build();

        Workspace workspace = assembler.assemble(student, hidden, base.resolve("work"));

        assertThat(workspace.directory().resolve("src/main/java/fixture/Calculator.java")).exists();
        assertThat(workspace.directory().resolve("src/test/java/fixture/AddTest.java")).exists();
        assertThat(workspace.hiddenFiles()).containsExactly(Path.of("src/test/java/fixture/AddTest.java"));
    }

    @Test
    void aHiddenTestOverridesAStudentFileAtTheSamePath(@TempDir Path base) throws IOException {
        Path student = Files.createDirectory(base.resolve("student"));
        write(student.resolve("src/test/java/GreeterTest.java"), "student: assertTrue(true)");
        var hidden = new TarBuilder().file("src/test/java/GreeterTest.java", "hidden: the real assertion").build();

        Workspace workspace = assembler.assemble(student, hidden, base.resolve("work"));

        assertThat(workspace.directory().resolve("src/test/java/GreeterTest.java"))
                .hasContent("hidden: the real assertion");
        assertThat(student.resolve("src/test/java/GreeterTest.java")).hasContent("student: assertTrue(true)");
    }

    @Test
    void afterCompilingTheHiddenSourcesAreGoneButEverythingElseStays(@TempDir Path base) throws IOException {
        Path student = Files.createDirectory(base.resolve("student"));
        write(student.resolve("src/main/java/fixture/Spy.java"), "class Spy {}");
        write(student.resolve("src/test/java/fixture/StudentTest.java"), "class StudentTest {}");
        var hidden = new TarBuilder()
                .file("src/test/java/fixture/HiddenTest.java", "class HiddenTest {}")
                .file("src/test/resources/cases.json", "[]")
                .build();
        Workspace workspace = assembler.assemble(student, hidden, base.resolve("work"));

        List<Path> removed = workspace.removeHiddenTestSources();

        assertThat(removed).containsExactly(Path.of("src/test/java/fixture/HiddenTest.java"));
        assertThat(workspace.directory().resolve("src/test/java/fixture/HiddenTest.java")).doesNotExist();
        assertThat(workspace.directory().resolve("src/test/resources/cases.json")).exists();
        assertThat(workspace.directory().resolve("src/test/java/fixture/StudentTest.java")).exists();
        assertThat(workspace.directory().resolve("src/main/java/fixture/Spy.java")).exists();
    }

    @Test
    void removingTheSourcesTwiceIsHarmless(@TempDir Path base) throws IOException {
        Path student = Files.createDirectory(base.resolve("student"));
        var hidden = new TarBuilder().file("src/test/java/HiddenTest.java", "class HiddenTest {}").build();
        Workspace workspace = assembler.assemble(student, hidden, base.resolve("work"));

        workspace.removeHiddenTestSources();

        assertThat(workspace.removeHiddenTestSources()).isEmpty();
    }

    @Test
    void aSourceOverriddenFromTheStudentIsRemovedToo(@TempDir Path base) throws IOException {
        Path student = Files.createDirectory(base.resolve("student"));
        write(student.resolve("src/test/java/GreeterTest.java"), "student version");
        var hidden = new TarBuilder().file("src/test/java/GreeterTest.java", "hidden version").build();
        Workspace workspace = assembler.assemble(student, hidden, base.resolve("work"));

        workspace.removeHiddenTestSources();

        assertThat(workspace.directory().resolve("src/test/java/GreeterTest.java")).doesNotExist();
    }

    @Test
    void anUnsafeArchiveAbortsTheAssembly(@TempDir Path base) throws IOException {
        Path student = Files.createDirectory(base.resolve("student"));
        var hidden = new TarBuilder().symlink("src/link", "/etc/passwd").build();

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> assembler.assemble(student, hidden, base.resolve("work")))
                .isInstanceOf(UnsafeArchiveException.class);
    }

    @Test
    void aFailedAssemblyLeavesTheWorkingDirectoryAsItIsForTheCallerToDiscard(@TempDir Path base)
            throws IOException {
        Path student = Files.createDirectory(base.resolve("student"));
        write(student.resolve("src/main/java/Calculator.java"), "class Calculator {}");
        Path work = base.resolve("work");
        var hidden = new TarBuilder().file("src/test/java/AddTest.java", "class AddTest {}")
                .symlink("src/link", "/etc/passwd").build();

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> assembler.assemble(student, hidden, work))
                .isInstanceOf(UnsafeArchiveException.class);

        assertThat(work.resolve("src/main/java/Calculator.java")).exists();
        assertThat(work.resolve("src/test/java/AddTest.java")).exists();
    }

    @Test
    void theWorkspaceReportsHowManyLinksOfTheStudentProjectWereSkipped(@TempDir Path base) throws IOException {
        Path student = Files.createDirectory(base.resolve("student"));
        write(student.resolve("A.java"), "class A {}");
        try {
            Files.createSymbolicLink(student.resolve("leak"), base);
        } catch (UnsupportedOperationException | IOException e) {
            org.junit.jupiter.api.Assumptions.abort("symbolic links are not available: " + e.getMessage());
        }
        var hidden = new TarBuilder().file("src/test/java/AddTest.java", "class AddTest {}").build();

        Workspace workspace = assembler.assemble(student, hidden, base.resolve("work"));

        assertThat(workspace.skippedLinks()).isEqualTo(1);
    }

    @Test
    void aWorkspaceWithoutLinksReportsNoneSkipped(@TempDir Path base) throws IOException {
        Path student = Files.createDirectory(base.resolve("student"));
        write(student.resolve("A.java"), "class A {}");

        Workspace workspace = assembler.assemble(
                student, new TarBuilder().file("T.java", "x").build(), base.resolve("work"));

        assertThat(workspace.skippedLinks()).isZero();
    }
}
