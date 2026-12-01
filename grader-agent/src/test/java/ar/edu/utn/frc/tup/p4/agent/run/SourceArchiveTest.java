package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.run.SourceArchive.PreparedInput;
import ar.edu.utn.frc.tup.p4.agent.run.TarFixtures.Builder;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** The student archive is laid out safely under the work directory (HU-3.2-T5). */
class SourceArchiveTest {

    private static final byte[] SUITES = "{\"schema\":\"sandbox.runner.suites/v1\"}".getBytes(StandardCharsets.UTF_8);

    @TempDir
    Path work;

    private PreparedInput prepare(Path folder, java.io.InputStream tar) throws RunException {
        PreparedInput input = SourceArchive.open(folder);
        try {
            SourceArchive.fill(input, tar, SUITES);
        } catch (RunException e) {
            input.close();
            throw e;
        }
        return input;
    }

    private PreparedInput prepare(byte[] tar) throws RunException {
        return prepare(work, new ByteArrayInputStream(tar));
    }

    @Test
    void aWorkDirectoryThatIsNotAFolderIsAnErrorOfTheRunFolderNotOfTheArchive() throws IOException {
        Path file = Files.createFile(work.resolve("a-file"));

        assertThatThrownBy(() -> SourceArchive.open(file))
                .isInstanceOf(RunException.class)
                .hasMessageContaining("run folder could not be created");
    }

    private void assertRejected(byte[] tar, String reason) {
        assertThatThrownBy(() -> prepare(tar)).isInstanceOf(RunException.class).hasMessageContaining(reason);
        assertThat(runFolders()).as("a rejected archive leaves nothing behind").isEmpty();
    }

    private java.util.List<Path> runFolders() {
        try (Stream<Path> children = Files.list(work)) {
            return children.toList();
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void extractsTheProjectWritesTheSuitesAndCreatesAnEmptyOutput() throws Exception {
        byte[] tar = new Builder()
                .dir("app/")
                .file("app/Main.java", "class Main {}")
                .file("README.md", "hi")
                .build();

        try (PreparedInput input = prepare(tar)) {
            assertThat(input.inputDir()).isEqualTo(input.runDir().resolve("input")).startsWith(work);
            assertThat(Files.readString(input.inputDir().resolve("app/Main.java"))).isEqualTo("class Main {}");
            assertThat(Files.readString(input.inputDir().resolve("README.md"))).isEqualTo("hi");
            assertThat(Files.readAllBytes(input.inputDir().resolve("suites.json"))).isEqualTo(SUITES);
            assertThat(input.outputDir()).isDirectory();
            try (Stream<Path> children = Files.list(input.outputDir())) {
                assertThat(children).isEmpty();
            }
        }
    }

    @Test
    void acceptsAGzipArchiveAndNormalizesLeadingDotSegments() throws Exception {
        byte[] tar = new Builder().file("./src/A.java", "a").buildGzip();

        try (PreparedInput input = prepare(tar)) {
            assertThat(input.inputDir().resolve("src/A.java")).exists();
        }
    }

    @Test
    void everyRunGetsItsOwnFolder() throws Exception {
        byte[] tar = new Builder().file("A.java", "a").build();

        try (PreparedInput first = prepare(tar); PreparedInput second = prepare(tar)) {
            assertThat(first.runDir()).isNotEqualTo(second.runDir());
        }
    }

    @Test
    void closeDeletesTheRunFolder() throws Exception {
        PreparedInput input = prepare(new Builder().file("a/B.java", "b").build());

        input.close();

        assertThat(input.runDir()).doesNotExist();
    }

    @Test
    void rejectsLinksAndSpecialEntries() {
        assertRejected(new Builder().symlink("link", "/etc/passwd").build(), "link or special");
        assertRejected(new Builder().hardlink("link", "A.java").build(), "link or special");
        assertRejected(new Builder().characterDevice("dev/null").build(), "link or special");
        assertRejected(new Builder().blockDevice("dev/sda").build(), "link or special");
        assertRejected(new Builder().fifo("named-pipe").build(), "link or special");
    }

    @Test
    void rejectsControlCharactersForeignSeparatorsAndEmptySegments() {
        assertRejected(new Builder().file("src/\rA.java", "x").build(), "control character");
        assertRejected(new Builder().file("src/\nA.java", "x").build(), "control character");
        assertRejected(new Builder().file("src/\tA.java", "x").build(), "control character");
        assertRejected(new Builder().file("src/\u0007A.java", "x").build(), "control character");
        assertRejected(new Builder().file("src/\u001BA.java", "x").build(), "control character");
        assertThatThrownBy(() -> ArchiveNames.segments("src\\A.java"))
                .isInstanceOf(RunException.class)
                .hasMessageContaining("absolute or foreign path");
        assertThatThrownBy(() -> ArchiveNames.segments("/src/A.java"))
                .isInstanceOf(RunException.class)
                .hasMessageContaining("absolute or foreign path");
        assertThatThrownBy(() -> ArchiveNames.segments("src//A.java"))
                .isInstanceOf(RunException.class)
                .hasMessageContaining("empty path segment");
    }

    @Test
    void acceptsExactLimitsForNameAndDepth() throws Exception {
        // 256 bytes in total, split in two components: Linux caps one component at 255 bytes (NAME_MAX)
        String exactName = "d/" + "é".repeat(127);
        assertThat(exactName.getBytes(StandardCharsets.UTF_8)).hasSize(SourceArchive.MAX_NAME_BYTES);
        try (PreparedInput input = prepare(new Builder().file(exactName, "x").build())) {
            assertThat(Files.readString(input.inputDir().resolve(exactName))).isEqualTo("x");
        }

        String exactDeep = "d/".repeat(SourceArchive.MAX_DEPTH - 1) + "F.java";
        try (PreparedInput input = prepare(new Builder().file(exactDeep, "x").build())) {
            assertThat(Files.readString(input.inputDir().resolve(exactDeep))).isEqualTo("x");
        }
    }

    @Test
    void rejectsNameOverLimitWithMultibyteUtf8() {
        String overName = "é".repeat(129);
        assertRejected(new Builder().file(overName, "x").build(), "too long");
    }

    @Test
    void rejectsPathsThatEscapeWithoutEchoingTheName() {
        for (String name : new String[] {"/abs-secret", "../up-secret", "a/../../up-secret"}) {
            assertThatThrownBy(() -> prepare(new Builder().file(name, "x").build()))
                    .isInstanceOf(RunException.class)
                    .hasMessageNotContaining("secret");
        }
        assertThat(runFolders()).isEmpty();
    }

    @Test
    void rejectsDuplicatesAndAFileWhereADirectoryWas() {
        assertRejected(new Builder().file("A.java", "1").file("A.java", "2").build(), "repeats");
        assertRejected(new Builder().file("a", "1").dir("a").build(), "repeats");
        assertRejected(new Builder().file("a", "1").file("a/B.java", "2").build(), "could not be extracted");
    }

    @Test
    void refusesToLetTheArchiveProvideSuitesJson() {
        assertRejected(new Builder().file("suites.json", "{}").build(), "suites.json");
        assertRejected(new Builder().dir("suites.json").build(), "suites.json");
    }

    @Test
    void theAnalysisPathAcceptsASuitesJsonAtTheRootBecauseItInjectsNone() throws Exception {
        PreparedInput input = SourceArchive.open(work);
        try (input) {
            SourceArchive.fill(input, new ByteArrayInputStream(new Builder().file("suites.json", "{}").build()));

            assertThat(Files.readString(input.inputDir().resolve("suites.json"))).isEqualTo("{}");
        }
    }

    @Test
    void aSuitesJsonDeeperInTheTreeIsJustAStudentFile() throws Exception {
        try (PreparedInput input = prepare(new Builder().file("app/suites.json", "{}").build())) {
            assertThat(input.inputDir().resolve("app/suites.json")).exists();
            assertThat(Files.readAllBytes(input.inputDir().resolve("suites.json"))).isEqualTo(SUITES);
        }
    }

    @Test
    void enforcesTheEntryCap() {
        Builder over = new Builder();
        for (int i = 0; i <= SourceArchive.MAX_ENTRIES; i++) {
            over.file("f" + i, "");
        }
        assertRejected(over.build(), "too many entries");
    }

    @Test
    void enforcesTheDepthAndTheNameLength() {
        String deep = "d/".repeat(SourceArchive.MAX_DEPTH) + "F.java";
        assertRejected(new Builder().file(deep, "x").build(), "too deep");
        assertRejected(new Builder().file("a".repeat(SourceArchive.MAX_NAME_BYTES + 1), "x").build(), "too long");
    }

    @Test
    void enforcesThePerFileCap() {
        byte[] tooBig = new byte[(int) SourceArchive.MAX_FILE_BYTES + 1];

        assertRejected(new Builder().file("Big.bin", tooBig).build(), "size limit");
    }

    @Test
    void enforcesTheTotalCap() {
        byte[] chunk = new byte[(int) SourceArchive.MAX_FILE_BYTES];
        Builder tar = new Builder();
        for (int i = 0; i <= SourceArchive.MAX_TOTAL_BYTES / SourceArchive.MAX_FILE_BYTES; i++) {
            tar.file("f" + i, chunk);
        }

        assertRejected(tar.build(), "size limit");
    }

    @Test
    void anUncheckedFailureWhileReadingIsARunExceptionAndLeavesNoFolder() {
        java.io.InputStream failing = new java.io.InputStream() {
            @Override
            public int read() {
                throw new IllegalStateException("tar reader blew up");
            }
        };

        assertThatThrownBy(() -> prepare(work, failing))
                .isInstanceOf(RunException.class)
                .hasMessageContaining("could not be extracted");
        assertThat(runFolders()).isEmpty();
    }

    @Test
    void aNegativeEntrySizeIsRejectedAndLeavesNoFolder() {
        byte[] tar = TarFixtures.withNegativeSize(new TarFixtures.Builder().file("A.java", "class A {}").build());

        assertRejected(tar, "could not be extracted");
        assertThat(runFolders()).isEmpty();
    }

    @Test
    void aTruncatedArchiveIsRejected() {
        byte[] whole = new Builder().file("A.java", "x".repeat(2000)).build();
        byte[] cut = java.util.Arrays.copyOf(whole, 700);

        assertThatThrownBy(() -> prepare(cut)).isInstanceOf(RunException.class);
        assertThat(runFolders()).isEmpty();
    }

    @Test
    void aSuitesJsonUnderGithubWrapperDoesNotCollideWithAgentSuitesJson() throws Exception {
        byte[] tar = new Builder()
                .file("owner-repo-0123abc/suites.json", "{\"student\": true}")
                .file("owner-repo-0123abc/src/Main.java", "class Main {}")
                .build();

        try (PreparedInput input = prepare(tar)) {
            assertThat(Files.readAllBytes(input.inputDir().resolve("suites.json"))).isEqualTo(SUITES);
            assertThat(Files.readString(input.inputDir().resolve("owner-repo-0123abc/suites.json")))
                    .isEqualTo("{\"student\": true}");
            assertThat(input.inputDir().resolve("owner-repo-0123abc/src/Main.java")).exists();
        }
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void setsPermissionsSoTheRunnerUserReadsTheInputAndWritesTheOutput() throws Exception {
        byte[] tar = new Builder().file("app/Main.java", "x").build();

        try (PreparedInput input = prepare(tar)) {
            assertThat(perms(input.inputDir())).isEqualTo("rwxr-xr-x");
            assertThat(perms(input.inputDir().resolve("app"))).isEqualTo("rwxr-xr-x");
            assertThat(perms(input.inputDir().resolve("app/Main.java"))).isEqualTo("rw-r--r--");
            assertThat(perms(input.inputDir().resolve("suites.json"))).isEqualTo("rw-r--r--");
            assertThat(perms(input.outputDir())).isEqualTo("rwxrwxrwx");
        }
    }

    private static String perms(Path path) throws IOException {
        return PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
    }
}
