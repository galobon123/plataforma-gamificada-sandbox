package ar.edu.utn.frc.tup.p4.runner.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The sources of the hidden tests are deleted before the student's code runs, so it cannot read what the tests
 * assert. Resources the tests need at run time stay.
 */
class HiddenTestSourcesTest {

    private static Path write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    @Test
    void deletesOnlyTheJavaSourcesOfTheGivenFiles(@TempDir Path work) throws IOException {
        write(work.resolve("src/test/java/AddTest.java"), "x");
        write(work.resolve("src/test/resources/cases.json"), "[]");
        write(work.resolve("src/main/java/Calculator.java"), "x");

        List<Path> removed = HiddenTestSources.remove(work, List.of(
                Path.of("src/test/java/AddTest.java"), Path.of("src/test/resources/cases.json")));

        assertThat(removed).containsExactly(Path.of("src/test/java/AddTest.java"));
        assertThat(work.resolve("src/test/java/AddTest.java")).doesNotExist();
        assertThat(work.resolve("src/test/resources/cases.json")).exists();
        assertThat(work.resolve("src/main/java/Calculator.java")).exists();
    }

    @Test
    void aFileThatIsAlreadyGoneIsNotAnError(@TempDir Path work) throws IOException {
        assertThat(HiddenTestSources.remove(work, List.of(Path.of("Missing.java")))).isEmpty();
    }

    @Test
    void refusesAPathThatEscapesTheWorkingDirectory(@TempDir Path base) throws IOException {
        Path work = Files.createDirectory(base.resolve("work"));
        Path outside = write(base.resolve("Outside.java"), "x");

        assertThatThrownBy(() -> HiddenTestSources.remove(work, List.of(Path.of("..", "Outside.java"))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(outside).exists();
    }

    @Test
    void theJavaExtensionIsMatchedIgnoringCaseSoNoSourceHidesBehindAnotherSpelling(@TempDir Path work)
            throws IOException {
        write(work.resolve("Secret.JAVA"), "x");
        write(work.resolve("Notes.java.txt"), "x");

        List<Path> removed = HiddenTestSources.remove(work, List.of(Path.of("Secret.JAVA"), Path.of("Notes.java.txt")));

        assertThat(removed).containsExactly(Path.of("Secret.JAVA"));
        assertThat(work.resolve("Secret.JAVA")).doesNotExist();
        assertThat(work.resolve("Notes.java.txt")).exists();
    }

    @Test
    void aDirectoryNamedLikeASourceIsLeftAlone(@TempDir Path work) throws IOException {
        Path directory = Files.createDirectories(work.resolve("cases.java"));
        write(directory.resolve("inside.txt"), "x");

        List<Path> removed = HiddenTestSources.remove(work, List.of(Path.of("cases.java")));

        assertThat(removed).isEmpty();
        assertThat(directory.resolve("inside.txt")).exists();
    }
}
