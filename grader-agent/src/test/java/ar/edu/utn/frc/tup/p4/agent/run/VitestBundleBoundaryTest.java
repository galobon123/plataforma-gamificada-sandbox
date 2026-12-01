package ar.edu.utn.frc.tup.p4.agent.run;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** Exact limits and non-regular entries of {@link VitestBundle}; the refusals are covered by {@code VitestBundleTest}. */
class VitestBundleBoundaryTest {

    private static final String GITHUB_PREFIX = "org-repo-sha/";
    private static final byte[] VALID_TESTS_TAR = new TarFixtures.Builder()
            .file("suite.test.js", "describe('suite', () => {})")
            .build();

    private static byte[] buildTarGz(String name, byte[] content) {
        return new TarFixtures.Builder().file(name, content).buildGzip();
    }

    @Test
    @DisplayName("A project with exactly the maximum entries the supervisor accepts is bundled whole")
    void exactMaximumEntriesAccepted() throws Exception {
        TarFixtures.Builder student = new TarFixtures.Builder();
        // 499 student files plus the one hidden test make MAX_ENTRIES
        for (int i = 1; i < VitestBundle.MAX_ENTRIES; i++) {
            student.file(GITHUB_PREFIX + "file" + i + ".js", "export const v" + i + " = " + i + ";");
        }

        Map<String, String> files = TarFixtures.files(VitestBundle.assemble(student.buildGzip(), VALID_TESTS_TAR));

        assertThat(files).hasSize(VitestBundle.MAX_ENTRIES).containsKey("suite.test.js");
    }

    @Test
    @DisplayName("A path with exactly the maximum depth is kept")
    void pathDepthExactlyAtLimitAccepted() throws Exception {
        String deepPath = "d/".repeat(VitestBundle.MAX_DEPTH - 1) + "target.js";
        byte[] studentTar = buildTarGz(GITHUB_PREFIX + deepPath, "export default 1;".getBytes(StandardCharsets.UTF_8));

        assertThat(TarFixtures.files(VitestBundle.assemble(studentTar, VALID_TESTS_TAR))).containsKey(deepPath);
    }

    @Test
    @DisplayName("A hidden test name of exactly the maximum UTF-8 length is kept")
    void entryNameExactLengthAccepted() throws Exception {
        // "dir/" (4) + 126 two-byte characters (252) = 256 bytes
        String exactName = "dir/" + "é".repeat(126);
        assertThat(exactName.getBytes(StandardCharsets.UTF_8)).hasSize(VitestBundle.MAX_NAME_BYTES);
        byte[] testsTar = new TarFixtures.Builder().file(exactName, "console.log(1);").build();
        byte[] studentTar = buildTarGz(GITHUB_PREFIX + "index.js", "console.log(0);".getBytes(StandardCharsets.UTF_8));

        assertThat(TarFixtures.files(VitestBundle.assemble(studentTar, testsTar))).containsKey(exactName);
    }

    @ParameterizedTest(name = "device file flag: {0}")
    @ValueSource(bytes = {TarConstants.LF_CHR, TarConstants.LF_BLK, TarConstants.LF_FIFO})
    @DisplayName("Special device files in the student archive are left out of the bundle")
    void specialDevicesInStudentArchiveSkipped(final byte flag) throws Exception {
        final byte[] normalContent = "export const a = 1;".getBytes(StandardCharsets.UTF_8);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (TarArchiveOutputStream tar = new TarArchiveOutputStream(out)) {
            tar.putArchiveEntry(new TarArchiveEntry(GITHUB_PREFIX + "dev/null", flag));
            tar.closeArchiveEntry();

            TarArchiveEntry normal = new TarArchiveEntry(GITHUB_PREFIX + "app.js");
            normal.setSize(normalContent.length);
            tar.putArchiveEntry(normal);
            tar.write(normalContent);
            tar.closeArchiveEntry();
        }

        byte[] bundle = VitestBundle.assemble(TarFixtures.gzip(out.toByteArray()), VALID_TESTS_TAR);

        assertThat(TarFixtures.files(bundle)).containsOnlyKeys("app.js", "suite.test.js");
    }

    @Test
    @DisplayName("A symlink in the instructor tests tar is left out of the bundle")
    void symlinkInTestsTarSkipped() throws Exception {
        byte[] testsTar = new TarFixtures.Builder()
                .symlink("symlink.js", "target.js")
                .file("real.test.js", "test()")
                .build();
        byte[] studentTar = buildTarGz(GITHUB_PREFIX + "index.js", "code()".getBytes(StandardCharsets.UTF_8));

        assertThat(TarFixtures.files(VitestBundle.assemble(studentTar, testsTar)))
                .containsOnlyKeys("index.js", "real.test.js");
    }
}
