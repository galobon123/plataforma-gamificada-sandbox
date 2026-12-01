package ar.edu.utn.frc.tup.p4.runner.suites;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Hostile or sloppy {@code suites.json} content that a lenient JSON parser would let through: whatever the runner
 * accepts is exactly what it will execute, so anything outside the strict format must be refused by name.
 */
class SuitesFileHostileContentTest {

    private static final String SUITE =
            "{\"id\": \"basicos\", \"classes\": [\"ej4.BasicTest\"], \"timeout_seconds\": 30}";
    private static final String VALID = "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" + SUITE + "]}";

    private static Path write(Path dir, String json) throws IOException {
        return Files.writeString(dir.resolve("suites.json"), json);
    }

    private static Path write(Path dir, byte[] bytes) throws IOException {
        return Files.write(dir.resolve("suites.json"), bytes);
    }

    @Test
    void anythingAfterTheClosingBraceIsRefusedSoASecondDocumentCannotRideAlong(@TempDir Path dir)
            throws IOException {
        for (String trailing : List.of(" garbage", "{\"schema\": \"x\"}", " 1", " ]", ",")) {
            Path file = write(dir, VALID + trailing);

            assertThatThrownBy(() -> SuitesFile.read(file)).as("trailing '%s'", trailing)
                    .isInstanceOf(InvalidSuitesException.class);
        }
    }

    @Test
    void jsonThatIsNotStrictlyStandardIsRefused(@TempDir Path dir) throws IOException {
        List<String> lenient = List.of(
                VALID.replace("\"id\"", "id"),
                VALID.replace("\"", "'"),
                "/* note */ " + VALID,
                VALID.replace("30}", "30,}"),
                VALID.replace("30}", "NaN}"),
                VALID.replace("\"suites\"", "// c\n\"suites\""),
                VALID.replace("30}", "030}"),
                VALID.replace("\"basicos\"", "\"bas\nicos\""));
        for (String json : lenient) {
            Path file = write(dir, json);

            assertThatThrownBy(() -> SuitesFile.read(file)).as(json).isInstanceOf(InvalidSuitesException.class);
        }
    }

    @Test
    void aNullOrWrongTypeInAnyFieldIsReportedWithThePathOfTheField(@TempDir Path dir) throws IOException {
        record Case(String suite, String expected) { }
        List<Case> cases = List.of(
                new Case("{\"id\": null, \"classes\": [\"a.B\"], \"timeout_seconds\": 5}", "suites[0].id"),
                new Case("{\"id\": 7, \"classes\": [\"a.B\"], \"timeout_seconds\": 5}", "suites[0].id"),
                new Case("{\"classes\": [\"a.B\"], \"timeout_seconds\": 5}", "suites[0].id"),
                new Case("{\"id\": \"a\", \"classes\": null, \"timeout_seconds\": 5}", "suites[0].classes"),
                new Case("{\"id\": \"a\", \"classes\": \"a.B\", \"timeout_seconds\": 5}", "suites[0].classes"),
                new Case("{\"id\": \"a\", \"classes\": [\"a.B\", 3], \"timeout_seconds\": 5}", "suites[0].classes[1]"),
                new Case("{\"id\": \"a\", \"classes\": [\"a.B\", null], \"timeout_seconds\": 5}",
                        "suites[0].classes[1]"),
                new Case("{\"id\": \"a\", \"classes\": [\"a.B\"], \"methods\": null, \"timeout_seconds\": 5}",
                        "suites[0].methods"),
                new Case("{\"id\": \"a\", \"classes\": [\"a.B\"], \"methods\": [[\"m\"]], \"timeout_seconds\": 5}",
                        "suites[0].methods[0]"),
                new Case("{\"id\": \"a\", \"classes\": [\"a.B\"], \"timeout_seconds\": null}",
                        "suites[0].timeout_seconds"),
                new Case("{\"id\": \"a\", \"classes\": [\"a.B\"], \"timeout_seconds\": true}",
                        "suites[0].timeout_seconds"),
                new Case("{\"id\": \"a\", \"classes\": [\"a.B\"], \"timeout_seconds\": 3.0}",
                        "suites[0].timeout_seconds"),
                new Case("{\"id\": \"a\", \"classes\": [\"a.B\"], \"timeout_seconds\": 5e0}",
                        "suites[0].timeout_seconds"));
        for (Case c : cases) {
            Path file = write(dir, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" + c.suite() + "]}");

            assertThatThrownBy(() -> SuitesFile.read(file)).as(c.suite())
                    .isInstanceOf(InvalidSuitesException.class).hasMessageContaining(c.expected());
        }
    }

    @Test
    void aTimeoutTooBigForALongIsRefusedInsteadOfWrappingAround(@TempDir Path dir) throws IOException {
        for (String huge : List.of("9223372036854775808", "99999999999999999999999999", "-9223372036854775809",
                "9223372036854775807", "-9223372036854775808")) {
            Path file = write(dir, VALID.replace("30}", huge + "}"));

            assertThatThrownBy(() -> SuitesFile.read(file)).as(huge).isInstanceOf(InvalidSuitesException.class)
                    .hasMessageContaining("timeout_seconds");
        }
    }

    @Test
    void theSchemaOfAnyOtherTypeIsReportedByItsKindNotAsAJavaException(@TempDir Path dir) throws IOException {
        for (String schema : List.of("null", "1", "true", "[]", "{}", "\"\"", "\"SANDBOX.RUNNER.SUITES/V1\"",
                "\" sandbox.runner.suites/v1\"")) {
            Path file = write(dir, "{\"schema\": " + schema + ", \"suites\": [" + SUITE + "]}");

            assertThatThrownBy(() -> SuitesFile.read(file)).as(schema).isInstanceOf(InvalidSuitesException.class)
                    .hasMessageContaining("schema must be \"sandbox.runner.suites/v1\"");
        }
    }

    @Test
    void everyKindOfByteOrderMarkIsRefusedAsABomNotAsGarbage(@TempDir Path dir) throws IOException {
        byte[] json = VALID.getBytes(StandardCharsets.UTF_8);
        byte[][] marks = {
            {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF},
            {(byte) 0xFE, (byte) 0xFF},
            {(byte) 0xFF, (byte) 0xFE},
            {0, 0, (byte) 0xFE, (byte) 0xFF},
            {(byte) 0xFF, (byte) 0xFE, 0, 0}};
        for (byte[] mark : marks) {
            byte[] content = new byte[mark.length + json.length];
            System.arraycopy(mark, 0, content, 0, mark.length);
            System.arraycopy(json, 0, content, mark.length, json.length);
            Path file = write(dir, content);

            assertThatThrownBy(() -> SuitesFile.read(file)).as("BOM of %d bytes starting %02x", mark.length, mark[0])
                    .isInstanceOf(InvalidSuitesException.class).hasMessageContaining("BOM");
        }
    }

    @Test
    void aTruncatedMultiByteCharacterAtTheEndIsInvalidUtf8(@TempDir Path dir) throws IOException {
        byte[] json = (VALID + "ñ").getBytes(StandardCharsets.UTF_8);
        byte[] truncated = java.util.Arrays.copyOf(json, json.length - 1);
        Path file = write(dir, truncated);

        assertThatThrownBy(() -> SuitesFile.read(file)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("UTF-8");
    }

    @Test
    void aNulByteHiddenAtTheVeryEndIsStillRefused(@TempDir Path dir) throws IOException {
        byte[] json = VALID.getBytes(StandardCharsets.UTF_8);
        byte[] withNul = java.util.Arrays.copyOf(json, json.length + 1);
        Path file = write(dir, withNul);

        assertThatThrownBy(() -> SuitesFile.read(file)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("NUL");
    }

    @Test
    void theSizeLimitIsInclusiveAndOneByteMoreIsRefused(@TempDir Path dir) throws IOException {
        Path exactly = write(dir, VALID + " ".repeat(SuitesFile.MAX_BYTES - VALID.length()));
        assertThat(Files.size(exactly)).isEqualTo(SuitesFile.MAX_BYTES);
        assertThat(SuitesFile.read(exactly).suites()).hasSize(1);

        Path oneMore = write(dir, VALID + " ".repeat(SuitesFile.MAX_BYTES - VALID.length() + 1));
        assertThatThrownBy(() -> SuitesFile.read(oneMore)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("bytes");
    }

    @Test
    void aSuiteIdOfExactlyTheMaximumLengthIsAcceptedAndOneMoreIsNot(@TempDir Path dir) throws IOException {
        Path exactly = write(dir, VALID.replace("basicos", "a".repeat(64)));
        assertThat(SuitesFile.read(exactly).suites().get(0).id()).hasSize(64);

        Path oneMore = write(dir, VALID.replace("basicos", "a".repeat(65)));
        assertThatThrownBy(() -> SuitesFile.read(oneMore)).isInstanceOf(InvalidSuitesException.class);
    }

    @Test
    void aClassNameOfExactlyTheMaximumLengthIsAcceptedAndOneMoreIsNot(@TempDir Path dir) throws IOException {
        Path exactly = write(dir, VALID.replace("ej4.BasicTest", "p." + "C".repeat(254)));
        assertThat(SuitesFile.read(exactly).suites().get(0).classes().get(0)).hasSize(256);

        Path oneMore = write(dir, VALID.replace("ej4.BasicTest", "p." + "C".repeat(255)));
        assertThatThrownBy(() -> SuitesFile.read(oneMore)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("length exceeds");
    }
}
