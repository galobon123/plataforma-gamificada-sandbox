package ar.edu.utn.frc.tup.p4.runner.compile;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The source finder decides what {@code javac} is told to compile from an untrusted student tree. */
class SourceFilesTest {

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win");
    }

    @TempDir
    Path root;

    private Path touch(String relative) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, "class X {}");
    }

    @Test
    void findsJavaSourcesRecursivelyInAStableOrder() throws IOException {
        Path b = touch("src/b/B.java");
        Path a = touch("src/a/A.java");
        Path top = touch("Top.java");

        assertThat(SourceFiles.find(root)).containsExactlyElementsOf(List.of(top, a, b).stream().sorted().toList());
    }

    @Test
    void ignoresNonJavaFilesAndDirectories() throws IOException {
        touch("README.md");
        touch("src/Main.kt");
        Files.createDirectories(root.resolve("dir.java"));

        assertThat(SourceFiles.find(root)).isEmpty();
    }

    @Test
    void leavesOutModuleInfoSoTheProjectStaysOnTheClasspath() throws IOException {
        touch("module-info.java");
        Path kept = touch("p/Kept.java");

        assertThat(SourceFiles.find(root)).containsExactly(kept);
    }

    @Test
    void skipsHiddenDirectoriesButNotTheRootEvenIfItIsHidden() throws IOException {
        touch(".git/hooks/Evil.java");
        touch("src/.cache/Stale.java");
        Path kept = touch("src/Real.java");

        assertThat(SourceFiles.find(root)).containsExactly(kept);

        Path hiddenRoot = Files.createDirectory(root.resolve(".workspace"));
        Path inside = Files.writeString(hiddenRoot.resolve("In.java"), "class In {}");
        assertThat(SourceFiles.find(hiddenRoot)).containsExactly(inside);
    }

    @Test
    void anUppercaseExtensionIsNotASourceButIsDetectedAsAWrongCaseFile() throws IOException {
        touch("src/Main.JAVA");

        assertThat(SourceFiles.find(root)).isEmpty();
        assertThat(SourceFiles.hasWrongCaseJavaFiles(root)).isTrue();
    }

    @Test
    void aTreeWithOnlyWellNamedSourcesHasNoWrongCaseFiles() throws IOException {
        touch("src/Main.java");

        assertThat(SourceFiles.hasWrongCaseJavaFiles(root)).isFalse();
    }

    @Test
    void wrongCaseFilesInsideHiddenDirectoriesAreNotReported() throws IOException {
        touch(".git/Other.JAVA");

        assertThat(SourceFiles.hasWrongCaseJavaFiles(root)).isFalse();
    }

    @Test
    void aSafeNameIsAccepted() {
        assertThat(SourceFiles.unsafeName(Path.of("src", "main", "Ok.java"))).isNull();
    }

    @Test
    void aQuoteInTheNameIsRefusedBecauseItCouldInjectCompilerOptions() {
        Assumptions.assumeFalse(isWindows(), "Windows refuses these characters in a path");
        String message = SourceFiles.unsafeName(Path.of("Hack\" -proc:only \".java"));

        assertThat(message).startsWith("a source file name has a quote or a control character");
    }

    @Test
    void aControlCharacterIsRefusedAndShownAsAQuestionMark() {
        Assumptions.assumeFalse(isWindows(), "Windows refuses these characters in a path");
        String message = SourceFiles.unsafeName(Path.of("Bad\tName.java"));

        assertThat(message).endsWith("Bad?Name.java");
    }

    @Test
    void theArgumentFileHasOneQuotedAbsolutePathPerLine() throws IOException {
        Path a = touch("A.java");
        Path b = touch("p/B.java");
        Path argFile = root.resolve("sources.args");

        SourceFiles.writeArgumentFile(List.of(a, b), argFile);

        assertThat(Files.readAllLines(argFile)).hasSize(2).allSatisfy(line -> assertThat(line).startsWith("\"")
                .endsWith("\""));
    }

    @Test
    void backslashesAreEscapedSoJavacReadsThePathBack() throws IOException {
        Path argFile = root.resolve("sources.args");
        Path source = root.resolve("A.java");

        SourceFiles.writeArgumentFile(List.of(source), argFile);

        String expected = "\"" + source.toAbsolutePath().toString().replace("\\", "\\\\") + "\"";
        assertThat(Files.readAllLines(argFile)).containsExactly(expected);
    }

    @Test
    void anEmptySourceListWritesAnEmptyArgumentFile() throws IOException {
        Path argFile = root.resolve("sources.args");

        SourceFiles.writeArgumentFile(List.of(), argFile);

        assertThat(Files.readAllLines(argFile)).isEmpty();
    }
}
