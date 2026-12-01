package ar.edu.utn.frc.tup.p4.runner.suites;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code suites.json} is written by the agent from the grading configuration of the professor, but the runner reads
 * it as input it does not trust: every shape it does not know is an error naming what is wrong.
 */
class SuitesFileTest {

    private static Path write(Path dir, String json) throws IOException {
        return Files.writeString(dir.resolve("suites.json"), json);
    }

    private static String suites(String... suiteObjects) {
        return "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" + String.join(",", suiteObjects) + "]}";
    }

    private static final String BASIC =
            "{\"id\": \"basicos\", \"classes\": [\"ej4.BasicTest\"], \"timeout_seconds\": 30}";

    @Test
    void readsAValidFile(@TempDir Path dir) throws IOException {
        SuitesSpec spec = SuitesFile.read(write(dir, suites(BASIC,
                "{\"id\": \"bordes\", \"classes\": [\"ej4.EdgeTest\"], \"methods\": [\"nullInput\", \"emptyList\"],"
                        + " \"timeout_seconds\": 60}")));

        assertThat(spec.suites()).hasSize(2);
        SuiteSpec first = spec.suites().get(0);
        assertThat(first.id()).isEqualTo("basicos");
        assertThat(first.classes()).containsExactly("ej4.BasicTest");
        assertThat(first.methods()).isEmpty();
        assertThat(first.timeout()).isEqualTo(Duration.ofSeconds(30));
        SuiteSpec second = spec.suites().get(1);
        assertThat(second.methods()).containsExactly("nullInput", "emptyList");
        assertThat(second.timeout()).isEqualTo(Duration.ofSeconds(60));
    }

    @Test
    void theContractExampleIsValid() throws IOException {
        Path example = Path.of("src/test/resources/contract/suites-v1.example.json");

        SuitesSpec spec = SuitesFile.read(example);

        assertThat(spec.suites()).isNotEmpty();
    }

    @Test
    void aSuiteMayListSeveralClassesButOnlyASingleClassCanNarrowToMethods(@TempDir Path dir) throws IOException {
        SuitesSpec spec = SuitesFile.read(write(dir, suites(
                "{\"id\": \"all\", \"classes\": [\"a.One\", \"a.Two\"], \"timeout_seconds\": 5}")));
        assertThat(spec.suites().get(0).classes()).containsExactly("a.One", "a.Two");

        Path bad = write(dir, suites(
                "{\"id\": \"all\", \"classes\": [\"a.One\", \"a.Two\"], \"methods\": [\"m\"], \"timeout_seconds\": 5}"));
        assertThatThrownBy(() -> SuitesFile.read(bad))
                .isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("methods");
    }

    @Test
    void unknownKeysAreErrorsAtEveryLevel(@TempDir Path dir) throws IOException {
        Path topLevel = write(dir, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" + BASIC + "], \"extra\": 1}");
        assertThatThrownBy(() -> SuitesFile.read(topLevel)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("extra");

        Path inSuite = write(dir, suites(
                "{\"id\": \"a\", \"classes\": [\"a.B\"], \"timeout_seconds\": 5, \"points\": 10}"));
        assertThatThrownBy(() -> SuitesFile.read(inSuite)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("points");
    }

    @Test
    void theSchemaMustBeExactlyTheOneThisRunnerKnows(@TempDir Path dir) throws IOException {
        for (String json : List.of(
                "{\"suites\": [" + BASIC + "]}",
                "{\"schema\": \"sandbox.runner.suites/v2\", \"suites\": [" + BASIC + "]}")) {
            Path file = write(dir, json);
            assertThatThrownBy(() -> SuitesFile.read(file)).isInstanceOf(InvalidSuitesException.class)
                    .hasMessageContaining("schema");
        }
    }

    @Test
    void thereMustBeAtLeastOneSuiteAndNotTooMany(@TempDir Path dir) throws IOException {
        Path none = write(dir, suites());
        assertThatThrownBy(() -> SuitesFile.read(none)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("at least one");

        String[] many = new String[SuitesFile.MAX_SUITES + 1];
        for (int i = 0; i < many.length; i++) {
            many[i] = "{\"id\": \"s" + i + "\", \"classes\": [\"a.B\"], \"timeout_seconds\": 5}";
        }
        Path tooMany = write(dir, suites(many));
        assertThatThrownBy(() -> SuitesFile.read(tooMany)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining(String.valueOf(SuitesFile.MAX_SUITES));
    }

    @Test
    void suiteIdsAreUniqueAndSafeToUseAsNames(@TempDir Path dir) throws IOException {
        Path twice = write(dir, suites(BASIC, BASIC));
        assertThatThrownBy(() -> SuitesFile.read(twice)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("basicos");

        Path caseInsensitiveTwice = write(dir, suites(
                "{\"id\": \"Basic\", \"classes\": [\"a.B\"], \"timeout_seconds\": 5}",
                "{\"id\": \"basic\", \"classes\": [\"a.C\"], \"timeout_seconds\": 5}"
        ));
        assertThatThrownBy(() -> SuitesFile.read(caseInsensitiveTwice)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("basic")
                .hasMessageContaining("Basic");

        for (String id : List.of("", " ", "a b", "../x", "a/b", "x".repeat(65), "caf\\u00e9", ".", "..", ".hidden", "-x", "a.")) {
            Path file = write(dir, suites("{\"id\": \"" + id + "\", \"classes\": [\"a.B\"], \"timeout_seconds\": 5}"));
            assertThatThrownBy(() -> SuitesFile.read(file)).as("id '%s'", id)
                    .isInstanceOf(InvalidSuitesException.class);
        }
    }

    @Test
    void classNamesMustBeJavaBinaryNames(@TempDir Path dir) throws IOException {
        for (String name : List.of("", "a/b/C", "a..B", ".A", "A.", "1A", "a.B c", "a.B;", "../Evil",
                "a." + "B".repeat(260))) {
            Path file = write(dir, suites("{\"id\": \"a\", \"classes\": [\"" + name + "\"], \"timeout_seconds\": 5}"));
            assertThatThrownBy(() -> SuitesFile.read(file)).as("class '%s'", name)
                    .isInstanceOf(InvalidSuitesException.class);
        }
        Path nested = write(dir, suites("{\"id\": \"a\", \"classes\": [\"fixture.Outer$Inner\"], \"timeout_seconds\": 5}"));
        assertThat(SuitesFile.read(nested).suites().get(0).classes()).containsExactly("fixture.Outer$Inner");
    }

    @Test
    void aSuiteNeedsClassesAndMethodsAreSimpleUniqueNames(@TempDir Path dir) throws IOException {
        Path noClasses = write(dir, suites("{\"id\": \"a\", \"classes\": [], \"timeout_seconds\": 5}"));
        assertThatThrownBy(() -> SuitesFile.read(noClasses)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("classes");

        for (String methods : List.of("[\"a b\"]", "[\"a.b\"]", "[\"1m\"]", "[\"m\", \"m\"]", "[\"\"]")) {
            Path file = write(dir, suites("{\"id\": \"a\", \"classes\": [\"a.B\"], \"methods\": " + methods
                    + ", \"timeout_seconds\": 5}"));
            assertThatThrownBy(() -> SuitesFile.read(file)).as(methods).isInstanceOf(InvalidSuitesException.class);
        }
    }

    @Test
    void theTimeoutIsRequiredPositiveAndBounded(@TempDir Path dir) throws IOException {
        for (String timeout : List.of("", ", \"timeout_seconds\": 0", ", \"timeout_seconds\": -1",
                ", \"timeout_seconds\": 1.5", ", \"timeout_seconds\": \"30\"",
                ", \"timeout_seconds\": " + (SuitesFile.MAX_TIMEOUT_SECONDS + 1))) {
            Path file = write(dir, suites("{\"id\": \"a\", \"classes\": [\"a.B\"]" + timeout + "}"));
            assertThatThrownBy(() -> SuitesFile.read(file)).as("'%s'", timeout)
                    .isInstanceOf(InvalidSuitesException.class);
        }
        Path atTheLimit = write(dir, suites("{\"id\": \"a\", \"classes\": [\"a.B\"], \"timeout_seconds\": "
                + SuitesFile.MAX_TIMEOUT_SECONDS + "}"));
        assertThat(SuitesFile.read(atTheLimit).suites().get(0).timeout())
                .isEqualTo(Duration.ofSeconds(SuitesFile.MAX_TIMEOUT_SECONDS));
    }

    @Test
    void aRepeatedKeyIsAnErrorEvenWhenTheLastValueWouldBeValid(@TempDir Path dir) throws IOException {
        Path inTheRoot = write(dir, "{\"schema\": \"sandbox.runner.suites/v1\", \"schema\": \"sandbox.runner.suites/v1\", "
                + "\"suites\": [" + BASIC + "]}");
        assertThatThrownBy(() -> SuitesFile.read(inTheRoot)).isInstanceOf(InvalidSuitesException.class);

        Path inASuite = write(dir, suites(
                "{\"id\": \"a\", \"id\": \"b\", \"classes\": [\"a.B\"], \"timeout_seconds\": 5}"));
        assertThatThrownBy(() -> SuitesFile.read(inASuite)).isInstanceOf(InvalidSuitesException.class);
    }

    @Test
    void malformedJsonAndWrongShapesAreReportedNotThrownRaw(@TempDir Path dir) throws IOException {
        for (String json : List.of("", "not json", "{", "[]", "null", "\"text\"", "{\"suites\": 5}",
                "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [1]}",
                "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": {\"a\": 1}}")) {
            Path file = write(dir, json);
            assertThatThrownBy(() -> SuitesFile.read(file)).as(json).isInstanceOf(InvalidSuitesException.class);
        }
    }

    @Test
    void theFileMustBeARegularFileOfBoundedSize(@TempDir Path dir) throws IOException {
        assertThatThrownBy(() -> SuitesFile.read(dir.resolve("missing.json"))).isInstanceOf(java.nio.file.NoSuchFileException.class);
        assertThatThrownBy(() -> SuitesFile.read(dir)).isInstanceOf(InvalidSuitesException.class);

        Path big = write(dir, suites(BASIC) + " ".repeat(SuitesFile.MAX_BYTES));
        assertThatThrownBy(() -> SuitesFile.read(big)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("bytes");
    }

    @Test
    void aSymbolicLinkIsNotFollowed(@TempDir Path dir) throws IOException {
        Path real = write(dir, suites(BASIC));
        Path link = dir.resolve("link.json");
        try {
            Files.createSymbolicLink(link, real);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("symbolic links are not available: " + e.getMessage());
        }

        assertThatThrownBy(() -> SuitesFile.read(link)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("regular file");
    }

    @Test
    void namesMustBeRealJavaIdentifiersNotJustAnyUnicodeLetterOrNumber(@TempDir Path dir) throws IOException {
        for (String name : List.of("com.foo².Test", "test½", "a.B①", "a\u0000b.C", "zero​width.C",
                "a.­", "tab\u0009.C")) {
            Path asClass = write(dir, suites("{\"id\": \"a\", \"classes\": [\"" + name.replace("\u0000", "\\u0000")
                    .replace("\u0009", "\\t") + "\"], \"timeout_seconds\": 5}"));
            assertThatThrownBy(() -> SuitesFile.read(asClass)).as("class %s", name.codePoints().boxed().toList())
                    .isInstanceOf(InvalidSuitesException.class);
        }
        for (String method : List.of("test½", "m²")) {
            Path asMethod = write(dir, suites("{\"id\": \"a\", \"classes\": [\"a.B\"], \"methods\": [\"" + method
                    + "\"], \"timeout_seconds\": 5}"));
            assertThatThrownBy(() -> SuitesFile.read(asMethod)).as("method %s", method)
                    .isInstanceOf(InvalidSuitesException.class);
        }
    }

    @Test
    void aStudentMayNameThingsWithAccentsLikeJavaAllows(@TempDir Path dir) throws IOException {
        Path file = write(dir, suites("{\"id\": \"area\", \"classes\": [\"ñandú.Cálculo\"], "
                + "\"methods\": [\"calcularÁrea\"], \"timeout_seconds\": 5}"));

        SuiteSpec suite = SuitesFile.read(file).suites().get(0);

        assertThat(suite.classes()).containsExactly("ñandú.Cálculo");
        assertThat(suite.methods()).containsExactly("calcularÁrea");
    }

    @Test
    void exactlyTheMostSuitesAreAccepted(@TempDir Path dir) throws IOException {
        String[] exactly = new String[SuitesFile.MAX_SUITES];
        for (int i = 0; i < exactly.length; i++) {
            exactly[i] = "{\"id\": \"s" + i + "\", \"classes\": [\"a.B\"], \"timeout_seconds\": 5}";
        }

        assertThat(SuitesFile.read(write(dir, suites(exactly))).suites()).hasSize(SuitesFile.MAX_SUITES);
    }

    @Test
    void reservedWordsAreRejectedAsIdentifiers(@TempDir Path dir) throws IOException {
        Path classKeyword = write(dir, suites("{\"id\": \"a\", \"classes\": [\"a.int.B\"], \"timeout_seconds\": 5}"));
        assertThatThrownBy(() -> SuitesFile.read(classKeyword))
                .isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("reserved keyword");

        Path methodKeyword = write(dir, suites("{\"id\": \"a\", \"classes\": [\"a.B\"], \"methods\": [\"true\"], \"timeout_seconds\": 5}"));
        assertThatThrownBy(() -> SuitesFile.read(methodKeyword))
                .isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("reserved keyword");

        Path classNull = write(dir, suites("{\"id\": \"a\", \"classes\": [\"null\"], \"timeout_seconds\": 5}"));
        assertThatThrownBy(() -> SuitesFile.read(classNull))
                .isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("reserved keyword");
    }

    @Test
    void aClassListedTwiceInASuiteIsRejectedAndAnEmptyMethodListMeansNoFilter(@TempDir Path dir) throws IOException {
        Path twice = write(dir, suites("{\"id\": \"a\", \"classes\": [\"a.B\", \"a.B\"], \"timeout_seconds\": 5}"));
        assertThatThrownBy(() -> SuitesFile.read(twice)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("twice");

        Path noFilter = write(dir, suites(
                "{\"id\": \"a\", \"classes\": [\"a.B\", \"a.C\"], \"methods\": [], \"timeout_seconds\": 5}"));
        assertThat(SuitesFile.read(noFilter).suites().get(0).methods()).isEmpty();
    }

    @Test
    void aDeeplyNestedFileIsAnInvalidFileNotAStackOverflow(@TempDir Path dir) throws IOException {
        String deep = "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": " + "[".repeat(20_000) + "]".repeat(20_000) + "}";

        Path file = write(dir, deep);

        assertThatThrownBy(() -> SuitesFile.read(file)).isInstanceOf(InvalidSuitesException.class);
    }

    @Test
    void theFileMustBeUtf8WithoutBOMAndWithoutNulBytes(@TempDir Path dir) throws IOException {
        String validJson = "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" + BASIC + "]}";

        byte[] utf8BOM = new byte[validJson.length() + 3];
        utf8BOM[0] = (byte) 0xEF; utf8BOM[1] = (byte) 0xBB; utf8BOM[2] = (byte) 0xBF;
        System.arraycopy(validJson.getBytes(java.nio.charset.StandardCharsets.UTF_8), 0, utf8BOM, 3, validJson.length());
        Path file = Files.write(dir.resolve("bom.json"), utf8BOM);
        assertThatThrownBy(() -> SuitesFile.read(file)).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("BOM");

        byte[] utf16BOM = new byte[validJson.length() * 2 + 2];
        utf16BOM[0] = (byte) 0xFE; utf16BOM[1] = (byte) 0xFF;
        Files.write(dir.resolve("utf16.json"), utf16BOM);
        assertThatThrownBy(() -> SuitesFile.read(dir.resolve("utf16.json"))).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("BOM");

        byte[] withNul = validJson.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        withNul[10] = 0;
        Files.write(dir.resolve("nul.json"), withNul);
        assertThatThrownBy(() -> SuitesFile.read(dir.resolve("nul.json"))).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("NUL");

        byte[] invalidUtf8 = validJson.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        invalidUtf8[10] = (byte) 0xFF;
        Files.write(dir.resolve("invalid_utf8.json"), invalidUtf8);
        assertThatThrownBy(() -> SuitesFile.read(dir.resolve("invalid_utf8.json"))).isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("UTF-8");
    }

    @Test
    void untrustedValuesAreTruncatedAndEscapedInErrorMessages(@TempDir Path dir) throws IOException {
        String hugeKey = "k".repeat(50_000);
        String badValue = "bad\n\u001b[31mvalue";
        Path file = write(dir, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" + BASIC + "], \"" + hugeKey + "\": \"1\"}");
        assertThatThrownBy(() -> SuitesFile.read(file))
                .isInstanceOf(InvalidSuitesException.class)
                .satisfies(e -> {
                    String msg = e.getMessage();
                    assertThat(msg).doesNotContain("\n").doesNotContain("\u001b");
                    assertThat(msg).contains("k".repeat(80) + "...");
                    assertThat(msg.length()).isLessThan(300);
                });

        Path file2 = write(dir, suites("{\"id\": \"bad\\n\\u001b[31mvalue\", \"classes\": [\"a.B\"], \"timeout_seconds\": 5}"));
        assertThatThrownBy(() -> SuitesFile.read(file2))
                .isInstanceOf(InvalidSuitesException.class)
                .satisfies(e -> {
                    String msg = e.getMessage();
                    assertThat(msg).doesNotContain("\n").doesNotContain("\u001b");
                    assertThat(msg).contains("\"bad\\u000a\\u001b[31mvalue\"");
                });
    }

    @Test
    void jacksonErrorMessagesAreBoundedAndSingleLine(@TempDir Path dir) throws IOException {
        String badKey = "bad\\nkey\\u001b".repeat(5_000);
        Path file = write(dir, "{\"schema\": \"sandbox.runner.suites/v1\", \"suites\": [" + BASIC + "], \"" + badKey + "\": 1, \"" + badKey + "\": 2}");
        assertThatThrownBy(() -> SuitesFile.read(file))
                .isInstanceOf(InvalidSuitesException.class)
                .satisfies(e -> {
                    String msg = e.getMessage();
                    assertThat(msg).contains("Duplicate Object property");
                    assertThat(msg).doesNotContain("\n").doesNotContain("\u001b");
                    assertThat(msg.length()).isLessThan(300);
                });
    }

    @Test
    void invalidJsonDoesNotChainJacksonExceptionAsCause(@TempDir Path dir) throws IOException {
        Path file = write(dir, "{\"bad\nkey\": 1}");
        assertThatThrownBy(() -> SuitesFile.read(file))
                .isInstanceOf(InvalidSuitesException.class)
                .hasNoCause()
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("\n").doesNotContain("\u001b"));
    }

    @Test
    void invalidJsonIncludesLineAndColumnNumberInError(@TempDir Path dir) throws IOException {
        String invalidJson = "{\n  \"schema\": \"sandbox.runner.suites/v1\",\n  \"suites\": [\n    bad\n  ]\n}";
        Path file = write(dir, invalidJson);
        assertThatThrownBy(() -> SuitesFile.read(file))
                .isInstanceOf(InvalidSuitesException.class)
                .hasNoCause()
                .hasMessageContaining("(line 4, column 5)");
    }

    @Test
    void aFifoIsRefusedAsNotARegularFile(@TempDir Path dir) throws IOException, InterruptedException {
        Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("linux"), "mkfifo is Linux-only");
        Path fifo = dir.resolve("suites.json");
        assertThat(new ProcessBuilder("mkfifo", fifo.toString()).start().waitFor()).isZero();

        assertThatThrownBy(() -> SuitesFile.read(fifo))
                .isInstanceOf(InvalidSuitesException.class)
                .hasMessageContaining("regular file");
    }

    @Test
    void anOpenThatBlocksOnAFifoTimesOutInsteadOfHanging(@TempDir Path dir) throws IOException, InterruptedException {
        Assumptions.assumeTrue(System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("linux"), "mkfifo is Linux-only");
        Path fifo = dir.resolve("suites.json");
        assertThat(new ProcessBuilder("mkfifo", fifo.toString()).start().waitFor()).isZero();
        long start = System.nanoTime();

        assertThatThrownBy(() -> SuitesFile.readBounded(fifo, Duration.ofMillis(300)))
                .isInstanceOf(IOException.class)
                .hasMessageContaining("timed out");

        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(4));
    }
}
