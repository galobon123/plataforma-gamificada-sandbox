package ar.edu.utn.frc.tup.p4.runner.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The hidden tests arrive as a tar the runner did not build, so every entry is judged before anything is written.
 */
class TarExtractorTest {

    private static final TarLimits LIMITS = new TarLimits(10, 1_000, 3_000, 256, 10);

    private final TarExtractor extractor = new TarExtractor(LIMITS);

    @Test
    void extractsRegularFilesAndDirectoriesAndReportsTheFiles(@TempDir Path target) throws IOException {
        var tar = new TarBuilder()
                .directory("src/test/java/fixture")
                .file("src/test/java/fixture/AddTest.java", "class AddTest {}")
                .file("src/test/resources/data.json", "{}")
                .build();

        List<Path> files = extractor.extract(tar, target);

        assertThat(target.resolve("src/test/java/fixture/AddTest.java")).hasContent("class AddTest {}");
        assertThat(target.resolve("src/test/resources/data.json")).hasContent("{}");
        assertThat(files).containsExactlyInAnyOrder(
                Path.of("src/test/java/fixture/AddTest.java"), Path.of("src/test/resources/data.json"));
    }

    @Test
    void aHiddenTestReplacesAStudentFileAtTheSamePath(@TempDir Path target) throws IOException {
        Path studentCopy = target.resolve("src/test/java/GreeterTest.java");
        Files.createDirectories(studentCopy.getParent());
        Files.writeString(studentCopy, "student version: always passes");

        extractor.extract(new TarBuilder().file("src/test/java/GreeterTest.java", "hidden version").build(), target);

        assertThat(studentCopy).hasContent("hidden version");
    }

    @Test
    void anEmptyArchiveExtractsNothing(@TempDir Path target) throws IOException {
        assertThat(extractor.extract(new TarBuilder().build(), target)).isEmpty();
    }

    @Test
    void refusesAnEntryThatClimbsOutOfTheTarget(@TempDir Path base) throws IOException {
        Path target = Files.createDirectory(base.resolve("target"));
        var tar = new TarBuilder().file("src/../../evil.txt", "x").build();

        assertThatThrownBy(() -> extractor.extract(tar, target))
                .isInstanceOf(UnsafeArchiveException.class)
                .hasMessageContaining("evil.txt");
        assertThat(base.resolve("evil.txt")).doesNotExist();
    }

    @Test
    void replacesASymbolicLinkPlantedAtParentPathWithoutFollowingIt(@TempDir Path base) throws IOException {
        Path target = Files.createDirectory(base.resolve("target"));
        Path outside = Files.createDirectory(base.resolve("outside"));
        try {
            Files.createSymbolicLink(target.resolve("src"), outside);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("this system does not allow creating symbolic links: " + e.getMessage());
        }
        var tar = new TarBuilder().file("src/Evil.java", "class Evil {}").build();

        extractor.extract(tar, target);

        assertThat(Files.isSymbolicLink(target.resolve("src"))).isFalse();
        assertThat(target.resolve("src")).isDirectory();
        assertThat(target.resolve("src/Evil.java")).hasContent("class Evil {}");
        try (var files = Files.list(outside)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void replacesASymbolicLinkAtTheFilePathInsteadOfFollowingIt(@TempDir Path base) throws IOException {
        Path target = Files.createDirectory(base.resolve("target"));
        Path victim = Files.writeString(base.resolve("victim.txt"), "untouched");
        try {
            Files.createSymbolicLink(target.resolve("Test.java"), victim);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("this system does not allow creating symbolic links: " + e.getMessage());
        }

        extractor.extract(new TarBuilder().file("Test.java", "hidden").build(), target);

        assertThat(victim).hasContent("untouched");
        assertThat(Files.isSymbolicLink(target.resolve("Test.java"))).isFalse();
        assertThat(target.resolve("Test.java")).hasContent("hidden");
    }

    @Test
    void refusesAnAbsoluteEntryName(@TempDir Path target) {
        var tar = new TarBuilder().file("/tmp/absolute.txt", "x").build();

        assertThatThrownBy(() -> extractor.extract(tar, target)).isInstanceOf(UnsafeArchiveException.class);
    }

    @Test
    void refusesSymbolicLinksHardLinksAndSpecialFiles(@TempDir Path target) {
        for (var tar : List.of(
                new TarBuilder().symlink("link", "/etc/passwd").build(),
                new TarBuilder().hardlink("hard", "other").build(),
                new TarBuilder().fifo("pipe").build())) {
            assertThatThrownBy(() -> extractor.extract(tar, target)).isInstanceOf(UnsafeArchiveException.class);
        }
    }

    @Test
    void refusesMoreEntriesThanTheLimit(@TempDir Path target) {
        var builder = new TarBuilder();
        for (int i = 0; i < LIMITS.maxEntries() + 1; i++) {
            builder.file("f" + i + ".txt", "x");
        }

        assertThatThrownBy(() -> extractor.extract(builder.build(), target))
                .isInstanceOf(UnsafeArchiveException.class)
                .hasMessageContaining("entries");
    }

    @Test
    void refusesAFileLargerThanThePerFileLimit(@TempDir Path target) {
        var tar = new TarBuilder().fileOfSize("big.txt", (int) LIMITS.maxFileBytes() + 1).build();

        assertThatThrownBy(() -> extractor.extract(tar, target))
                .isInstanceOf(UnsafeArchiveException.class)
                .hasMessageContaining("big.txt");
    }

    @Test
    void refusesAnArchiveLargerThanTheTotalLimit(@TempDir Path target) {
        var tar = new TarBuilder()
                .fileOfSize("a.txt", 1_000).fileOfSize("b.txt", 1_000).fileOfSize("c.txt", 1_000)
                .fileOfSize("d.txt", 1).build();

        assertThatThrownBy(() -> extractor.extract(tar, target))
                .isInstanceOf(UnsafeArchiveException.class)
                .hasMessageContaining("total");
    }

    @Test
    void replacesADirectoryWithAFileAtTheSamePath(@TempDir Path target) throws IOException {
        Files.createDirectories(target.resolve("src"));
        var tar = new TarBuilder().file("src", "now a file").build();

        extractor.extract(tar, target);

        assertThat(target.resolve("src")).isRegularFile().hasContent("now a file");
    }

    @Test
    void replacesAFileWithADirectoryWhenWritingChildFile(@TempDir Path target) throws IOException {
        Files.writeString(target.resolve("src"), "a file, not a directory");
        var tar = new TarBuilder().file("src/Test.java", "x").build();

        extractor.extract(tar, target);

        assertThat(target.resolve("src")).isDirectory();
        assertThat(target.resolve("src/Test.java")).hasContent("x");
    }

    @Test
    void limitsMustBePositive() {
        assertThatThrownBy(() -> new TarLimits(0, 1, 1, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TarLimits(1, 0, 1, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TarLimits(1, 1, 0, 1, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TarLimits(1, 1, 1, 0, 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new TarLimits(1, 1, 1, 1, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesAFileThatAppearsTwiceInTheArchive(@TempDir Path target) {
        var tar = new TarBuilder().file("src/Test.java", "first").file("src/Test.java", "second").build();

        assertThatThrownBy(() -> extractor.extract(tar, target))
                .isInstanceOf(UnsafeArchiveException.class)
                .hasMessageContaining("twice");
    }

    @Test
    void aLongNameCarriedByAPaxHeaderIsAccepted(@TempDir Path target) throws IOException {
        String longDirectory = "d".repeat(60) + "/" + "e".repeat(60) + "/" + "f".repeat(60);
        var tar = new TarBuilder().file(longDirectory + "/LongNameTest.java", "class LongNameTest {}").build();

        List<Path> files = extractor.extract(tar, target);

        assertThat(files).containsExactly(Path.of(longDirectory, "LongNameTest.java"));
        assertThat(target.resolve(longDirectory).resolve("LongNameTest.java")).exists();
    }

    @Test
    void aLongNameCarriedByAPaxHeaderCannotHideADotDotElement(@TempDir Path base) throws IOException {
        Path target = Files.createDirectory(base.resolve("target"));
        String name = "d".repeat(120) + "/../../escaped.txt";
        var tar = new TarBuilder().file(name, "x").build();

        assertThatThrownBy(() -> extractor.extract(tar, target)).isInstanceOf(UnsafeArchiveException.class);
        assertThat(base.resolve("escaped.txt")).doesNotExist();
    }

    @Test
    void theLimitPerFileCannotExceedTheTotal() {
        assertThatThrownBy(() -> new TarLimits(1, 10, 5, 256, 10))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("per file");
    }

    @Test
    void namesWithTheDotSlashPrefixOfTarDotAreNormalized(@TempDir Path target) throws IOException {
        var tar = new TarBuilder()
                .directory("./")
                .directory("./src/test/java")
                .file("./src/test/java/AddTest.java", "class AddTest {}")
                .build();

        List<Path> files = extractor.extract(tar, target);

        assertThat(files).containsExactly(Path.of("src/test/java/AddTest.java"));
        assertThat(target.resolve("src/test/java/AddTest.java")).hasContent("class AddTest {}");
    }

    @Test
    void anEntryNamedAsTheTargetItselfCannotBeAFile(@TempDir Path target) {
        var tar = new TarBuilder().file(".", "x").build();

        assertThatThrownBy(() -> extractor.extract(tar, target)).isInstanceOf(IOException.class);
    }

    @Test
    void aPathOfExactlyTheLimitIsAcceptedAndOneCharacterMoreIsRefused(@TempDir Path target) throws IOException {
        String directories = ("d".repeat(50) + "/").repeat(4);
        String atTheLimit = directories + "f".repeat(256 - directories.length());
        assertThat(atTheLimit).hasSize(256);

        extractor.extract(new TarBuilder().file(atTheLimit, "x").build(), target);
        assertThat(target.resolve(atTheLimit)).exists();

        var tooLong = new TarBuilder().file(atTheLimit + "f", "x").build();
        assertThatThrownBy(() -> extractor.extract(tooLong, target))
                .isInstanceOf(UnsafeArchiveException.class)
                .hasMessageContaining("bytes");
    }

    @Test
    void aPathOfTenLevelsIsAcceptedAndElevenAreRefused(@TempDir Path target) throws IOException {
        extractor.extract(new TarBuilder().file("a/b/c/d/e/f/g/h/i/Test.java", "x").build(), target);
        assertThat(target.resolve("a/b/c/d/e/f/g/h/i/Test.java")).exists();

        var tooDeep = new TarBuilder().file("a/b/c/d/e/f/g/h/i/j/Test.java", "x").build();
        assertThatThrownBy(() -> extractor.extract(tooDeep, target))
                .isInstanceOf(UnsafeArchiveException.class)
                .hasMessageContaining("levels");
    }

    @Test
    void refusesControlCharactersAndEmptySegmentsInANameLikeTheSupervisorDoes(@TempDir Path target) {
        for (String name : List.of("src/Bad\u0001.java", "src/Tab\t.java", "src//Test.java")) {
            var tar = new TarBuilder().file(name, "x").build();
            assertThatThrownBy(() -> extractor.extract(tar, target))
                    .as(name)
                    .isInstanceOf(UnsafeArchiveException.class);
        }
    }

    @Test
    void refusesADirectoryNamedTwiceAndAFileNamedLikeADirectoryLikeTheSupervisorDoes(@TempDir Path target) {
        var twice = new TarBuilder().directory("src").directory("src").build();
        assertThatThrownBy(() -> extractor.extract(twice, target))
                .isInstanceOf(UnsafeArchiveException.class)
                .hasMessageContaining("twice");

        var sameName = new TarBuilder().directory("lib").file("lib", "x").build();
        assertThatThrownBy(() -> extractor.extract(sameName, target))
                .isInstanceOf(UnsafeArchiveException.class);
    }

    @Test
    void aCompressedArchiveIsRefusedInsteadOfExtractingNothing(@TempDir Path target) throws IOException {
        var out = new java.io.ByteArrayOutputStream();
        try (var gzip = new java.util.zip.GZIPOutputStream(out)) {
            gzip.write(new TarBuilder().file("src/Test.java", "x").build().readAllBytes());
        }
        var compressed = new java.io.ByteArrayInputStream(out.toByteArray());

        assertThatThrownBy(() -> extractor.extract(compressed, target)).isInstanceOf(IOException.class);
        assertThat(target.resolve("src/Test.java")).doesNotExist();
    }

    @Test
    void theDefaultLimitsAreTheOnesOfTheSupervisor() {
        TarLimits defaults = TarLimits.supervisorDefaults();

        assertThat(defaults.maxEntries()).isEqualTo(500);
        assertThat(defaults.maxPathLength()).isEqualTo(256);
        assertThat(defaults.maxDepth()).isEqualTo(10);
        assertThat(defaults.maxTotalBytes()).isEqualTo(2 * 1024 * 1024);
    }

    @Test
    void bytesThatAreNotATarAreRefusedInsteadOfExtractingNothing(@TempDir Path target) {
        var garbage = new java.io.ByteArrayInputStream("this is not a tar archive at all".repeat(40).getBytes());

        assertThatThrownBy(() -> extractor.extract(garbage, target))
                .isInstanceOf(UnsafeArchiveException.class)
                .hasMessageContaining("not a tar");
    }

    @Test
    void aStreamWithNoBytesAtAllIsNotATarEither(@TempDir Path target) {
        var empty = new java.io.ByteArrayInputStream(new byte[0]);

        assertThatThrownBy(() -> extractor.extract(empty, target)).isInstanceOf(UnsafeArchiveException.class);
    }

    @Test
    void theTrailingSlashOfADirectoryIsNotCountedInItsLength(@TempDir Path target) throws IOException {
        String name = ("d".repeat(50) + "/").repeat(4) + "e".repeat(52);
        assertThat(name).hasSize(256);

        extractor.extract(new TarBuilder().directory(name).build(), target);

        assertThat(target.resolve(name)).isDirectory();
    }

    @Test
    void theLengthOfANameIsMeasuredInBytesLikeTheSupervisorDoes(@TempDir Path target) throws IOException {
        String directories = ("\u00e9".repeat(30) + "/").repeat(4);
        String atTheLimit = directories + "\u00e9".repeat(6);
        assertThat(atTheLimit.getBytes(java.nio.charset.StandardCharsets.UTF_8)).hasSize(256);

        extractor.extract(new TarBuilder().file(atTheLimit, "x").build(), target);
        assertThat(target.resolve(atTheLimit)).exists();

        var oneByteMore = new TarBuilder().file(atTheLimit + "x", "x").build();
        assertThatThrownBy(() -> extractor.extract(oneByteMore, target))
                .isInstanceOf(UnsafeArchiveException.class)
                .hasMessageContaining("bytes");
    }

    @Test
    void aRegularFileWrittenWithTheOldTypeFlagIsAccepted(@TempDir Path target) throws IOException {
        var tar = new TarBuilder().oldTypeFile("src/Old.java", "class Old {}").build();

        assertThat(extractor.extract(tar, target)).containsExactly(Path.of("src/Old.java"));
        assertThat(target.resolve("src/Old.java")).hasContent("class Old {}");
    }

    @Test
    void anArchiveThatStartsWithAnEmptyBlockMustBeEmptyAllTheWay(@TempDir Path target) throws IOException {
        byte[] emptyArchive = new byte[1024];
        assertThat(extractor.extract(new java.io.ByteArrayInputStream(emptyArchive), target)).isEmpty();

        byte[] zerosThenGarbage = new byte[1024 + 64];
        java.util.Arrays.fill(zerosThenGarbage, 1024, zerosThenGarbage.length, (byte) 'x');
        assertThatThrownBy(() -> extractor.extract(new java.io.ByteArrayInputStream(zerosThenGarbage), target))
                .isInstanceOf(UnsafeArchiveException.class)
                .hasMessageContaining("after");
    }
}
