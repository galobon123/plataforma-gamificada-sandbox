package ar.edu.utn.frc.tup.p4.agent.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.run.TarFixtures.Builder;
import ar.edu.utn.frc.tup.p4.runner.workspace.TarExtractor;
import ar.edu.utn.frc.tup.p4.runner.workspace.TarLimits;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The tests tarball becomes the stdin tar of the runner (HU-3.2-T3, contract 4.1). */
class TestsArchiveTest {

    private static final String ROOT = "owner-repo-0123abc/";
    private static final String TESTS = "template/tests/generated/";
    private static final String BASE = ROOT + TESTS;

    private static Builder tarball() {
        return new Builder();
    }

    private static void assertRejected(byte[] tarball, String reason) {
        assertThatThrownBy(() -> TestsArchive.repack(tarball, TESTS))
                .isInstanceOf(RunException.class)
                .hasMessageContaining(reason);
    }

    @Test
    void stripsThePrefixAndReRootsTheJavaFilesUnderTheTestsPath() throws RunException {
        byte[] tar = tarball()
                .dir(ROOT)
                .dir(BASE)
                .file(BASE + "ej4/BasicTest.java", "class BasicTest {}")
                .file(BASE + "GeneratedChallengeTests.java", "class Generated {}")
                .build();

        Map<String, String> files = TarFixtures.files(TestsArchive.repack(tar, TESTS));

        assertThat(files).containsOnlyKeys("ej4/BasicTest.java", "GeneratedChallengeTests.java")
                .containsEntry("ej4/BasicTest.java", "class BasicTest {}");
    }

    @Test
    void keepsOnlyJavaFilesSoGradingConfigAndCasesNeverReachTheStudent() throws RunException {
        byte[] tar = tarball()
                .file(BASE + "grading.yml", "secret: true")
                .file(BASE + "cases.json", "{}")
                .file(BASE + "A.java", "class A {}")
                .file(BASE + "A.java.bak", "old")
                .file(ROOT + "template/starter/Main.java", "class Main {}")
                .file(ROOT + "template/tests/other/Other.java", "class Other {}")
                .file("pax_global_header_like.java", "x")
                .build();

        assertThat(TarFixtures.files(TestsArchive.repack(tar, TESTS))).containsOnlyKeys("A.java");
    }

    @Test
    void theReferenceSolutionOfTheTeacherNeverReachesTheJavaRunner() throws RunException {
        byte[] tar = tarball()
                .file(BASE + "reference/ar/edu/utn/student/StudentService.java", "class StudentService {}")
                .file(BASE + "src/test/java/ar/edu/utn/student/StudentServiceTest.java", "class StudentServiceTest {}")
                .build();

        assertThat(TarFixtures.files(TestsArchive.repack(tar, TESTS)))
                .containsOnlyKeys("src/test/java/ar/edu/utn/student/StudentServiceTest.java");
    }

    @Test
    void aSpringBundleCarriesTheHiddenTestsButNotTheReferenceSolution() throws RunException {
        byte[] tests = TestsArchive.repack(tarball()
                .file(BASE + "reference/ar/edu/utn/student/StudentService.java", "class Reference {}")
                .file(BASE + "src/test/java/ar/edu/utn/student/StudentServiceTest.java", "class StudentServiceTest {}")
                .build(), TESTS, TestLanguage.JAVA);
        byte[] source = tarball()
                .file(ROOT + "src/main/java/ar/edu/utn/student/StudentService.java", "class StudentService {}")
                .build();

        Map<String, String> files = TarFixtures.files(JavaBundle.assemble(source, tests));

        assertThat(files).containsOnlyKeys("src/main/java/ar/edu/utn/student/StudentService.java",
                        "src/test/java/ar/edu/utn/student/StudentServiceTest.java")
                .containsEntry("src/main/java/ar/edu/utn/student/StudentService.java", "class StudentService {}");
    }

    @Test
    void acceptsGzipAndPlainTarballsAlike() throws RunException {
        Builder content = tarball().file(BASE + "A.java", "class A {}");
        byte[] plain = content.build();
        byte[] zipped = TarFixtures.gzip(plain);

        assertThat(TestsArchive.repack(zipped, TESTS)).isEqualTo(TestsArchive.repack(plain, TESTS));
    }

    @Test
    void theTestsPathMayOrMayNotEndWithASlash() throws RunException {
        byte[] tar = tarball().file(BASE + "A.java", "class A {}").build();

        assertThat(TestsArchive.repack(tar, "template/tests/generated"))
                .isEqualTo(TestsArchive.repack(tar, TESTS));
    }

    @Test
    void theRunnerAcceptsWhatWeProduce(@TempDir Path target) throws IOException, RunException {
        byte[] tar = tarball()
                .file(BASE + "a/b/c/D.java", "class D {}")
                .file(BASE + "E.java", "class E {}")
                .build();

        byte[] stdin = TestsArchive.repack(tar, TESTS);
        List<Path> written = new TarExtractor(TarLimits.supervisorDefaults())
                .extract(new ByteArrayInputStream(stdin), target);

        assertThat(written).extracting(Path::toString)
                .containsExactlyInAnyOrder(Path.of("a/b/c/D.java").toString(), "E.java");
        assertThat(Files.readString(target.resolve("a/b/c/D.java"))).isEqualTo("class D {}");
    }

    @Test
    void rejectsATarballWithoutTestsUnderThePath() {
        assertRejected(tarball().file(ROOT + "README.md", "x").build(), "no test source");
        assertThatThrownBy(() -> TestsArchive.repack(tarball().file(ROOT + "README.md", "x").build(), TESTS))
                .isInstanceOf(TestsArchiveEmptyException.class)
                .hasMessage("tests archive has no test source under the tests path");
    }

    @Test
    void rejectsLinksUnderTheTestsPathButIgnoresOnesOutsideIt() throws RunException {
        assertRejected(tarball().symlink(BASE + "A.java", "/etc/passwd").build(), "link or special");
        assertRejected(tarball().hardlink(BASE + "A.java", "B.java").build(), "link or special");
        assertRejected(tarball().characterDevice(BASE + "dev/null.java").build(), "link or special");
        assertRejected(tarball().blockDevice(BASE + "dev/sda.java").build(), "link or special");
        assertRejected(tarball().fifo(BASE + "pipe.java").build(), "link or special");

        byte[] outside = tarball()
                .symlink(ROOT + "template/starter/link", "../../x")
                .file(BASE + "A.java", "class A {}")
                .build();
        assertThat(TarFixtures.files(TestsArchive.repack(outside, TESTS))).containsOnlyKeys("A.java");
    }

    @Test
    void oddNamesElsewhereInTheRepositoryAreIgnored() throws RunException {
        byte[] tar = tarball()
                .file(ROOT + "docs/oddname.txt", "x")
                .file(ROOT + "notes/../elsewhere.md", "x")
                .file(BASE + "A.java", "class A {}")
                .build();

        assertThat(TarFixtures.files(TestsArchive.repack(tar, TESTS))).containsOnlyKeys("A.java");
    }

    @Test
    void namesUnderTheTestsPathAreStillValidated() {
        for (String name : List.of(BASE + "secret-name/A.java", BASE + "../secret-name/A.java")) {
            byte[] tar = tarball().file(name, "x").file(BASE + "B.java", "class B {}").build();

            assertThatThrownBy(() -> TestsArchive.repack(tar, TESTS))
                    .as("entry %s", name)
                    .isInstanceOf(RunException.class)
                    .hasMessageNotContaining("secret-name");
        }
    }

    @Test
    void aNegativeEntrySizeIsRejected() {
        byte[] tar = TarFixtures.withNegativeSize(tarball().file(BASE + "A.java", "class A {}").build());

        assertRejected(tar, "could not be read");
    }

    @Test
    void rejectsAbsoluteAndParentPathsWithoutEchoingTheName() {
        for (String name : List.of("/secret-name/A.java", ROOT + "template/../secret-name/A.java")) {
            assertThatThrownBy(() -> TestsArchive.repack(tarball().file(name, "x").build(), TESTS))
                    .isInstanceOf(RunException.class)
                    .hasMessageNotContaining("secret-name");
        }
    }

    @Test
    void rejectsADuplicateFile() {
        assertRejected(tarball().file(BASE + "A.java", "1").file(BASE + "A.java", "2").build(), "repeats");
    }

    @Test
    void acceptsExactlyTheEntryCapAndRejectsOneMore() throws RunException {
        Builder atCap = tarball();
        for (int i = 0; i < TestsArchive.MAX_ENTRIES; i++) {
            atCap.file(BASE + "T" + i + ".java", "x");
        }
        assertThat(TarFixtures.files(TestsArchive.repack(atCap.build(), TESTS))).hasSize(TestsArchive.MAX_ENTRIES);

        Builder over = tarball();
        for (int i = 0; i <= TestsArchive.MAX_ENTRIES; i++) {
            over.file(BASE + "T" + i + ".java", "x");
        }
        assertRejected(over.build(), "more files");
    }

    @Test
    void enforcesTheNameLengthInBytes() {
        // split in two components: Linux caps one component at 255 bytes (NAME_MAX)
        String longest = "d/" + "a".repeat(TestsArchive.MAX_NAME_BYTES - "d/".length() - ".java".length()) + ".java";
        assertThat(TestsArchive.MAX_NAME_BYTES).isEqualTo(longest.length());
        byte[] fits = tarball().file(BASE + longest, "x").build();
        assertThat(catchRunException(fits)).isNull();

        assertRejected(tarball().file(BASE + "a" + longest, "x").build(), "too long");
        // 2 bytes per character: 129 characters are 258 bytes
        assertRejected(tarball().file(BASE + "é".repeat(129) + ".java", "x").build(), "too long");
    }

    @Test
    void enforcesTheDepth() {
        String ten = "a/b/c/d/e/f/g/h/i/J.java";
        assertThat(catchRunException(tarball().file(BASE + ten, "x").build())).isNull();
        assertRejected(tarball().file(BASE + "z/" + ten, "x").build(), "too deep");
    }

    @Test
    void enforcesThePerFileAndTotalSizes() {
        byte[] oneMiB = new byte[(int) TestsArchive.MAX_FILE_BYTES];
        assertThat(catchRunException(tarball().file(BASE + "A.java", oneMiB).build())).isNull();
        assertRejected(tarball().file(BASE + "A.java", new byte[oneMiB.length + 1]).build(), "per-file");

        Builder twoMiB = tarball().file(BASE + "A.java", oneMiB).file(BASE + "B.java", oneMiB);
        assertThat(catchRunException(twoMiB.build())).isNull();
        assertRejected(tarball().file(BASE + "A.java", oneMiB).file(BASE + "B.java", oneMiB)
                .file(BASE + "C.java", "x").build(), "total size");
    }

    @Test
    void rejectsBytesThatAreNotATarball() {
        assertThatThrownBy(() -> TestsArchive.repack("not a tar at all".getBytes(), TESTS))
                .isInstanceOf(RunException.class);
    }

    @Test
    void rejectsAnArchiveThatEndsInsideATestFile() {
        byte[] whole = tarball().file(BASE + "A.java", "class A {}".repeat(100)).build();
        byte[] cut = java.util.Arrays.copyOf(whole, 700);

        assertRejected(cut, "could not be read");
    }

    @Test
    void rejectsHostileCharactersUnderTestsPath() {
        assertRejected(tarball().file(BASE + "src/\rA.java", "class A {}").build(), "control character");
        assertRejected(tarball().file(BASE + "src/\nA.java", "class A {}").build(), "control character");
        assertRejected(tarball().file(BASE + "src/\tA.java", "class A {}").build(), "control character");



    }

    @Test
    void rejectsAnEmptyOrParentTestsPath() {
        byte[] tar = tarball().file(BASE + "A.java", "x").build();

        assertThatThrownBy(() -> TestsArchive.repack(tar, "")).isInstanceOf(RunException.class);
        assertThatThrownBy(() -> TestsArchive.repack(tar, "../tests")).isInstanceOf(RunException.class);
        assertThatThrownBy(() -> TestsArchive.repack(tar, "/tests")).isInstanceOf(RunException.class);
    }

    private static RunException catchRunException(byte[] tarball) {
        try {
            TestsArchive.repack(tarball, TESTS);
            return null;
        } catch (RunException e) {
            return e;
        }
    }
}
