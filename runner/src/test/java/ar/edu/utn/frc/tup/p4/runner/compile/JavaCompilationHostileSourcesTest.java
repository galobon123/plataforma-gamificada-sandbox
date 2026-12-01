package ar.edu.utn.frc.tup.p4.runner.compile;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Odd but plausible contents of a student project: whatever javac says about them is the student's grade, never a
 * crash of the runner, and nothing outside the project may sneak into the compilation.
 */
class JavaCompilationHostileSourcesTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(60);

    private final JavaCompilation compilation = new JavaCompilation();

    private static Path source(Path root, String relative, byte[] content) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.write(file, content);
    }

    private static Path source(Path root, String relative, String content) throws IOException {
        return source(root, relative, content.getBytes(StandardCharsets.UTF_8));
    }

    private CompilationOutcome compile(Path base, Path work) throws Exception {
        return compilation.compile(work, base.resolve("classes"), List.of(), TIMEOUT);
    }

    @Test
    void aSourceSavedInLatin1WithAnAccentIsAStudentErrorNotACrash(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        byte[] latin1 = "package fixture;\npublic class Latin { String s = \"camión\"; }\n"
                .getBytes(StandardCharsets.ISO_8859_1);
        source(work, "src/main/java/fixture/Latin.java", latin1);

        CompilationOutcome outcome = compile(base, work);

        assertThat(outcome.isInfrastructureFailure()).isFalse();
        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.STUDENT_ERROR);
        assertThat(outcome.diagnostics()).contains("Latin.java").contains("unmappable");
    }

    @Test
    void aSymbolicLinkNamedLikeASourceDoesNotPullAFileFromOutsideTheProject(@TempDir Path base) throws Exception {
        Path outside = source(base, "outside/Outside.java", "package fixture;\npublic class Outside { }\n");
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/Fine.java", "package fixture;\npublic class Fine { }\n");
        try {
            Files.createSymbolicLink(work.resolve("src/main/java/fixture/Linked.java"), outside);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("symbolic links are not available: " + e.getMessage());
        }

        CompilationOutcome outcome = compile(base, work);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
        assertThat(base.resolve("classes/fixture/Fine.class")).isRegularFile();
        assertThat(base.resolve("classes/fixture/Outside.class")).doesNotExist();
    }

    @Test
    void sourceNamesWithDollarsSpacesAndNonAsciiLettersAreAllCompiled(@TempDir Path base) throws Exception {
        Path work = base.resolve("work");
        source(work, "src/main/java/fixture/Inner$Like.java", "package fixture;\npublic class Inner$Like { }\n");
        source(work, "src/main/java/fixture/ñandú.java", "package fixture;\npublic class ñandú { }\n");
        source(work, "src/main/java/my dir/Spaced.java", "package spaced;\npublic class Spaced { }\n");

        CompilationOutcome outcome = compile(base, work);

        assertThat(outcome.kind()).isEqualTo(CompilationOutcome.Kind.COMPILED);
        assertThat(base.resolve("classes/fixture/Inner$Like.class")).isRegularFile();
        assertThat(base.resolve("classes/fixture/ñandú.class")).isRegularFile();
        assertThat(base.resolve("classes/spaced/Spaced.class")).isRegularFile();
    }
}
