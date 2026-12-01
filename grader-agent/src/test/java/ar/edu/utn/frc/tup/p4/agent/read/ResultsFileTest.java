package ar.edu.utn.frc.tup.p4.agent.read;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * results.json comes out of the student's container: it is read as hostile
 * input (D3).
 */
class ResultsFileTest {

    private static Path results(Path dir) {
        return dir.resolve("results.json");
    }

    private static void assertRefused(Path dir, long max, CauseCode code) {
        assertThatThrownBy(() -> ResultsFile.read(dir, max))
                .isInstanceOf(ResultsFileException.class)
                .satisfies(e -> assertThat(((ResultsFileException) e).code()).isEqualTo(code));
    }

    @Test
    void readsARegularFile(@TempDir Path dir) throws Exception {
        Files.writeString(results(dir), "{}");

        assertThat(ResultsFile.read(dir, 100)).containsExactly('{', '}');
    }

    @Test
    void anEmptyFileIsReadAsNoBytes(@TempDir Path dir) throws Exception {
        Files.createFile(results(dir));

        assertThat(ResultsFile.read(dir, 100)).isEmpty();
    }

    @Test
    void aFileExactlyAtTheCapIsRead(@TempDir Path dir) throws Exception {
        Files.write(results(dir), new byte[10]);

        assertThat(ResultsFile.read(dir, 10)).hasSize(10);
    }

    @Test
    void aFileOverTheCapIsTooLarge(@TempDir Path dir) throws IOException {
        Files.write(results(dir), new byte[11]);

        assertRefused(dir, 10, CauseCode.RESULTS_TOO_LARGE);
    }

    @Test
    void aMissingFileIsResultsMissing(@TempDir Path dir) {
        assertRefused(dir, 10, CauseCode.RESULTS_MISSING);
    }

    @Test
    void aDirectoryIsNotARegularFile(@TempDir Path dir) throws IOException {
        Files.createDirectory(results(dir));

        assertRefused(dir, 10, CauseCode.RESULTS_NOT_REGULAR_FILE);
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void aSymbolicLinkIsNotFollowed(@TempDir Path dir) throws IOException {
        Path secret = Files.writeString(dir.resolve("host-secret.txt"), "{}");
        Path out = Files.createDirectory(dir.resolve("out"));
        Files.createSymbolicLink(results(out), secret);

        assertRefused(out, 100, CauseCode.RESULTS_NOT_REGULAR_FILE);
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    void aFifoIsRefusedWithoutBlocking(@TempDir Path dir) throws Exception {
        Process mkfifo = new ProcessBuilder("mkfifo", results(dir).toString()).start();
        assertThat(mkfifo.waitFor()).isZero();

        assertRefused(dir, 100, CauseCode.RESULTS_NOT_REGULAR_FILE);
    }

    @Test
    void theMessageNeverRepeatsTheFile(@TempDir Path dir) throws IOException {
        Files.writeString(results(dir), "leak_me_42".repeat(10));

        assertThatThrownBy(() -> ResultsFile.read(dir, 10))
                .isInstanceOf(ResultsFileException.class)
                .message().doesNotContain("leak_me_42");
    }

    @Test
    void anUnboundedCapStillReadsANormalFile(@TempDir Path dir) throws Exception {
        Files.writeString(results(dir), "{}");

        assertThat(ResultsFile.read(dir, Long.MAX_VALUE)).hasSize(2);
    }

    @Test
    void theEffectiveLimitNeverReachesTheArrayLimit() {
        assertThat(ResultsFile.effectiveLimit(Long.MAX_VALUE)).isEqualTo(Integer.MAX_VALUE - 9L);
        assertThat(ResultsFile.effectiveLimit(Integer.MAX_VALUE)).isEqualTo(Integer.MAX_VALUE - 9L);
        assertThat(ResultsFile.effectiveLimit(10)).isEqualTo(10L);
    }

    @Test
    void readsAnotherNamedFileWithItsOwnCap(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("analysis-summary.json"), "{}");

        assertThat(ResultsFile.read(dir, "analysis-summary.json", 100)).containsExactly('{', '}');
        assertThatThrownBy(() -> ResultsFile.read(dir, "analysis-summary.json", 1))
                .isInstanceOf(ResultsFileException.class)
                .hasMessageContaining("analysis-summary.json is over 1 bytes");
        assertThatThrownBy(() -> ResultsFile.read(dir, "pmd-report.xml", 100))
                .isInstanceOf(ResultsFileException.class)
                .satisfies(e -> assertThat(((ResultsFileException) e).code()).isEqualTo(CauseCode.RESULTS_MISSING))
                .hasMessageContaining("pmd-report.xml does not exist");
    }
}
