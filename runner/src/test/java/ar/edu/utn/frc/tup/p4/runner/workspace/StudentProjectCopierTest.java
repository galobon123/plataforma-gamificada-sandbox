package ar.edu.utn.frc.tup.p4.runner.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The student's code is read-only for the runner, so the runner works on a copy it can modify.
 */
class StudentProjectCopierTest {

    private static Path write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    @Test
    void copiesTheWholeTreeKeepingPathsAndContent(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        write(source.resolve("src/main/java/fixture/Calculator.java"), "class Calculator {}");
        write(source.resolve("README.md"), "hello");
        Path destination = base.resolve("work");

        StudentProjectCopier.Result result = StudentProjectCopier.copy(source, destination);

        assertThat(destination.resolve("src/main/java/fixture/Calculator.java")).hasContent("class Calculator {}");
        assertThat(destination.resolve("README.md")).hasContent("hello");
        assertThat(result.filesCopied()).isEqualTo(2);
        assertThat(result.linksSkipped()).isZero();
    }

    @Test
    void copiesEmptyDirectories(@TempDir Path base) throws IOException {
        Path source = Files.createDirectories(base.resolve("student/src/empty"));
        Path destination = base.resolve("work");

        StudentProjectCopier.copy(base.resolve("student"), destination);

        assertThat(destination.resolve("src/empty")).isDirectory();
        assertThat(source).isDirectory();
    }

    @ParameterizedTest
    @ValueSource(strings = {"bin/Compiled.class", "lib/dependency.jar", "bin/Compiled.CLASS", "lib/dependency.JaR"})
    void studentBinariesAreSkippedAndCountedWithoutUsingTheCopyBudget(String relative, @TempDir Path base)
            throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        Path binary = write(source.resolve(relative), "binary data".repeat(100));
        write(source.resolve("A.java"), "class A {}");
        Path destination = base.resolve("work");

        StudentProjectCopier.Result result = assertDoesNotThrow(
                () -> StudentProjectCopier.copy(source, destination, new CopyLimits(1, 10)));

        assertThat(destination.resolve(relative)).doesNotExist();
        assertThat(destination.resolve("A.java")).hasContent("class A {}");
        assertThat(result.filesCopied()).isEqualTo(1);
        assertThat(result.linksSkipped()).isEqualTo(1);
        assertThat(binary).hasContent("binary data".repeat(100));
    }

    @Test
    void resourcesAndDirectoriesContainingBinarySuffixesAreStillCopied(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        write(source.resolve("notes.class.txt"), "resource");
        write(source.resolve("library.jar.backup"), "backup");
        write(source.resolve("sources.jar/A.java"), "class A {}");
        Path destination = base.resolve("work");

        StudentProjectCopier.Result result = StudentProjectCopier.copy(source, destination);

        assertThat(destination.resolve("notes.class.txt")).hasContent("resource");
        assertThat(destination.resolve("library.jar.backup")).hasContent("backup");
        assertThat(destination.resolve("sources.jar/A.java")).hasContent("class A {}");
        assertThat(result.filesCopied()).isEqualTo(3);
        assertThat(result.linksSkipped()).isZero();
    }

    @Test
    void rejectsMoreThanOneThousandEmptyDirectoriesBeforeCreatingTheExcess(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        for (int i = 0; i < 1_001; i++) {
            Files.createDirectory(source.resolve("d" + i));
        }
        Path destination = base.resolve("work");

        assertThatThrownBy(() -> StudentProjectCopier.copy(source, destination))
                .isInstanceOf(OversizedProjectException.class)
                .hasMessageContaining("directories");

        try (var children = Files.list(destination)) {
            assertThat(children.count()).isEqualTo(1_000);
        }
    }

    @Test
    void rejectsThirtyDirectoryLevelsBeforeCreatingTheFirstExcessLevel(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        Path deep = source;
        for (int i = 0; i < 30; i++) {
            deep = Files.createDirectory(deep.resolve("d"));
        }
        Path destination = base.resolve("work");

        assertThatThrownBy(() -> StudentProjectCopier.copy(source, destination))
                .isInstanceOf(OversizedProjectException.class)
                .hasMessageContaining("directory levels");

        assertThat(destination.resolve("d/".repeat(20))).isDirectory();
        assertThat(destination.resolve("d/".repeat(21))).doesNotExist();
    }

    @Test
    void exactlyOneThousandChildDirectoriesAreAllowed(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        for (int i = 0; i < 1_000; i++) {
            Files.createDirectory(source.resolve("d" + i));
        }
        Path destination = base.resolve("work");

        StudentProjectCopier.Result result = StudentProjectCopier.copy(source, destination);

        try (var children = Files.list(destination)) {
            assertThat(children.count()).isEqualTo(1_000);
        }
        assertThat(result.filesCopied()).isZero();
    }

    @Test
    void aSourceAtExactlyTwentyDirectoryLevelsIsCopied(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        String relative = "d/".repeat(20) + "A.java";
        write(source.resolve(relative), "class A {}");
        Path destination = base.resolve("work");

        StudentProjectCopier.Result result = StudentProjectCopier.copy(source, destination);

        assertThat(destination.resolve(relative)).hasContent("class A {}");
        assertThat(result.filesCopied()).isEqualTo(1);
    }

    @Test
    void customDirectoryBudgetIncludesNestedDirectoriesButNotTheRoot(@TempDir Path base) throws IOException {
        Path source = Files.createDirectories(base.resolve("student/a/b"));
        Path destination = base.resolve("work");

        assertThatThrownBy(() -> StudentProjectCopier.copy(base.resolve("student"), destination,
                new CopyLimits(10, 100, 1, 10)))
                .isInstanceOf(OversizedProjectException.class)
                .hasMessageContaining("directories");

        assertThat(source).isDirectory();
        assertThat(destination.resolve("a")).isDirectory();
        assertThat(destination.resolve("a/b")).doesNotExist();
    }

    @Test
    void customDepthBudgetAppliesBeforeCreatingADeeperDirectory(@TempDir Path base) throws IOException {
        Path source = Files.createDirectories(base.resolve("student/a/b"));
        Path destination = base.resolve("work");

        assertThatThrownBy(() -> StudentProjectCopier.copy(base.resolve("student"), destination,
                new CopyLimits(10, 100, 10, 1)))
                .isInstanceOf(OversizedProjectException.class)
                .hasMessageContaining("directory levels");

        assertThat(source).isDirectory();
        assertThat(destination.resolve("a")).isDirectory();
        assertThat(destination.resolve("a/b")).doesNotExist();
    }

    @Test
    void aFileAtTheExactCustomDirectoryAndDepthLimitsIsCopied(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        write(source.resolve("a/A.java"), "class A {}");
        Path destination = base.resolve("work");

        StudentProjectCopier.Result result = StudentProjectCopier.copy(source, destination, new CopyLimits(1, 10, 1, 1));

        assertThat(destination.resolve("a/A.java")).hasContent("class A {}");
        assertThat(result.filesCopied()).isEqualTo(1);
        assertThat(result.linksSkipped()).isZero();
    }

    @Test
    void skippedDirectoryLinksDoNotUseTheDirectoryBudget(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        Path external = Files.createDirectory(base.resolve("external"));
        try {
            Files.createSymbolicLink(source.resolve("link1"), external);
            Files.createSymbolicLink(source.resolve("link2"), external);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("this system does not allow creating symbolic links: " + e.getMessage());
        }
        write(source.resolve("a/A.java"), "class A {}");
        Path destination = base.resolve("work");

        StudentProjectCopier.Result result = StudentProjectCopier.copy(source, destination, new CopyLimits(1, 10, 1, 1));

        assertThat(destination.resolve("a/A.java")).hasContent("class A {}");
        assertThat(destination.resolve("link1")).doesNotExist();
        assertThat(destination.resolve("link2")).doesNotExist();
        assertThat(result.linksSkipped()).isEqualTo(2);
    }

    @Test
    void directoryAndDepthLimitsMustBePositive() {
        assertThatThrownBy(() -> new CopyLimits(1, 1, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CopyLimits(1, 1, -1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CopyLimits(1, 1, 1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CopyLimits(1, 1, 1, -1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void theSourceIsNeverModified(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        Path file = write(source.resolve("A.java"), "original");
        Path destination = base.resolve("work");

        StudentProjectCopier.copy(source, destination);
        Files.writeString(destination.resolve("A.java"), "changed in the copy");

        assertThat(file).hasContent("original");
    }

    @Test
    void symbolicLinksAreSkippedNotFollowed(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        Path secret = write(base.resolve("secret.txt"), "not part of the student's project");
        try {
            Files.createSymbolicLink(source.resolve("leak.txt"), secret);
            Files.createSymbolicLink(source.resolve("leakDir"), base);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("this system does not allow creating symbolic links: " + e.getMessage());
        }
        write(source.resolve("A.java"), "class A {}");
        Path destination = base.resolve("work");

        StudentProjectCopier.Result result = StudentProjectCopier.copy(source, destination);

        assertThat(destination.resolve("leak.txt")).doesNotExist();
        assertThat(destination.resolve("leakDir")).doesNotExist();
        assertThat(destination.resolve("A.java")).exists();
        assertThat(result.linksSkipped()).isEqualTo(2);
    }

    @Test
    void refusesASourceThatIsNotADirectory(@TempDir Path base) throws IOException {
        Path file = write(base.resolve("file.txt"), "x");

        assertThatThrownBy(() -> StudentProjectCopier.copy(file, base.resolve("work"))).isInstanceOf(IOException.class);
    }

    @Test
    void refusesADestinationInsideTheSource(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        write(source.resolve("A.java"), "x");

        assertThatThrownBy(() -> StudentProjectCopier.copy(source, source.resolve("work")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("inside");
    }

    @Test
    void refusesADestinationThatIsNotEmpty(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        Path destination = Files.createDirectory(base.resolve("work"));
        write(destination.resolve("stale.txt"), "left by someone else");

        assertThatThrownBy(() -> StudentProjectCopier.copy(source, destination))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("not empty");
    }

    @Test
    void aDestinationOnADriveThatDoesNotExistFailsWithAnIOExceptionNotANullPointer(@TempDir Path base)
            throws IOException {
        Path missingRoot = null;
        for (char letter = 'Z'; letter >= 'D' && missingRoot == null; letter--) {
            Path candidate = Path.of(letter + ":\\");
            if (!Files.exists(candidate)) {
                missingRoot = candidate;
            }
        }
        Assumptions.assumeTrue(missingRoot != null && missingRoot.getRoot() != null,
                "this system has no unmapped drive letter to point at");
        Path source = Files.createDirectory(base.resolve("student"));
        Path destination = missingRoot.resolve("work");

        assertThatThrownBy(() -> StudentProjectCopier.copy(source, destination)).isInstanceOf(IOException.class);
    }

    @Test
    void refusesAProjectWithMoreFilesThanTheLimit(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        write(source.resolve("A.java"), "x");
        write(source.resolve("B.java"), "x");
        write(source.resolve("C.java"), "x");

        assertThatThrownBy(() -> StudentProjectCopier.copy(source, base.resolve("work"), new CopyLimits(2, 1_000)))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("files");
    }

    @Test
    void refusesAProjectLargerThanTheLimitInBytes(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        write(source.resolve("Big.java"), "x".repeat(60));
        write(source.resolve("Bigger.java"), "x".repeat(60));

        assertThatThrownBy(() -> StudentProjectCopier.copy(source, base.resolve("work"), new CopyLimits(10, 100)))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("bytes");
    }

    @Test
    void aProjectExactlyAtTheLimitsIsCopied(@TempDir Path base) throws IOException {
        Path source = Files.createDirectory(base.resolve("student"));
        write(source.resolve("A.java"), "x".repeat(50));
        write(source.resolve("B.java"), "x".repeat(50));

        StudentProjectCopier.Result result =
                StudentProjectCopier.copy(source, base.resolve("work"), new CopyLimits(2, 100));

        assertThat(result.filesCopied()).isEqualTo(2);
    }

    @Test
    void theCopyLimitsMustBePositive() {
        assertThatThrownBy(() -> new CopyLimits(0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CopyLimits(1, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
