package ar.edu.utn.frc.tup.p4.runner.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The shape of {@code results.json} is a contract with the agent (HU-4.4): every key, every enum value and the
 * absence of any message or trace are pinned here.
 */
class ResultsJsonWriterTest {

    private static final JsonMapper PARSER = JsonMapper.builder().build();
    private static final Set<String> CONTRACT_KEYS = Set.of(
            "schema", "compilation", "status", "reason", "suites", "id", "discovered", "class_name", "method_name",
            "invocations", "suite", "tags");

    private final ResultsJsonWriter writer = new ResultsJsonWriter();

    private static RunnerResults exampleResults() {
        TestId adds = new TestId("fixture.AddTest", "adds");
        TestId addsEach = new TestId("fixture.AddTest", "addsEachValue");
        TestId loop = new TestId("fixture.LoopTest", "neverEnds");
        return new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("calculator", SuiteStatus.COMPLETED, List.of(adds, addsEach)),
                        new SuiteResult("slow", SuiteStatus.TIMEOUT, List.of(loop))),
                List.of(new Invocation("calculator", adds, List.of("fast"), InvocationStatus.PASSED),
                        new Invocation("calculator", addsEach, List.of(), InvocationStatus.PASSED),
                        new Invocation("calculator", addsEach, List.of(), InvocationStatus.FAILED)));
    }

    private static JsonNode golden() throws IOException {
        try (InputStream in = ResultsJsonWriterTest.class.getResourceAsStream("/contract/results-v1.example.json")) {
            return PARSER.readTree(in);
        }
    }

    private static void collectKeys(JsonNode node, Set<String> into) {
        node.properties().forEach(entry -> {
            into.add(entry.getKey());
            collectKeys(entry.getValue(), into);
        });
        node.values().forEach(child -> collectKeys(child, into));
    }

    @Test
    void theRenderedJsonIsExactlyTheV1ExampleOfTheContract() throws IOException {
        JsonNode rendered = PARSER.readTree(writer.render(exampleResults()));

        assertThat(rendered).isEqualTo(golden());
    }

    @Test
    void rendersV2WhenMetricsArePresent() {
        TestId test = new TestId("p.T", "m");
        RunnerResults results = new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("s", SuiteStatus.TIMEOUT, List.of(test), 200L, 1000L)),
                List.of(new Invocation("s", test, List.of(), InvocationStatus.ERROR)));

        JsonNode root = PARSER.readTree(writer.render(results));
        assertThat(root.get("schema").asString()).isEqualTo("sandbox.runner.results/v2");
        JsonNode suiteNode = root.get("suites").get(0);
        assertThat(suiteNode.get("cpu_stall_ms").asLong()).isEqualTo(200L);
        assertThat(suiteNode.get("wall_ms").asLong()).isEqualTo(1000L);
    }

    @Test
    void onlyContractKeysAppearSoNoMessageNorTraceCanLeak() {
        Set<String> keys = new TreeSet<>();
        collectKeys(PARSER.readTree(writer.render(exampleResults())), keys);

        assertThat(keys).isSubsetOf(CONTRACT_KEYS);
    }

    @Test
    void tagsWithQuotesAndBackslashesStayValidJson() {
        TestId test = new TestId("fixture.TagTest", "tagged");
        List<String> tags = List.of("say \"hi\"", "back\slash", "line\nbreak");
        RunnerResults results = new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("s", SuiteStatus.COMPLETED, List.of(test))),
                List.of(new Invocation("s", test, tags, InvocationStatus.PASSED)));

        JsonNode parsed = PARSER.readTree(writer.render(results));

        List<String> roundTrip = new ArrayList<>();
        parsed.get("invocations").get(0).get("tags").forEach(tag -> roundTrip.add(tag.asString()));
        assertThat(roundTrip).isEqualTo(tags);
    }

    @Test
    void aFailedCompilationWithReasonRendersTheReason() {
        JsonNode parsed = PARSER.readTree(
                writer.render(new RunnerResults(CompilationStatus.FAILED, "project_too_large", List.of(), List.of())));

        assertThat(parsed.get("compilation").get("status").asString()).isEqualTo("FAILED");
        assertThat(parsed.get("compilation").get("reason").asString()).isEqualTo("project_too_large");
    }

    @Test
    void anOkCompilationDoesNotRenderReason() {
        JsonNode parsed = PARSER.readTree(
                writer.render(new RunnerResults(CompilationStatus.OK, List.of(), List.of())));

        assertThat(parsed.get("compilation").get("status").asString()).isEqualTo("OK");
        assertThat(parsed.get("compilation").has("reason")).isFalse();
    }

    @Test
    void aFailedCompilationRendersEmptyListsNotMissingOnes() {
        JsonNode parsed = PARSER.readTree(
                writer.render(new RunnerResults(CompilationStatus.FAILED, List.of(), List.of())));

        assertThat(parsed.get("compilation").get("status").asString()).isEqualTo("FAILED");
        assertThat(parsed.get("suites").isArray()).isTrue();
        assertThat(parsed.get("suites")).isEmpty();
        assertThat(parsed.get("invocations")).isEmpty();
    }

    @Test
    void renderingTheSameResultsTwiceGivesTheSameText() {
        assertThat(writer.render(exampleResults())).isEqualTo(writer.render(exampleResults()));
    }

    @Test
    void writeCreatesResultsJsonInTheOutputDirectory(@TempDir Path out) throws IOException {
        Path written = writer.write(out, exampleResults());

        assertThat(written).isEqualTo(out.resolve("results.json"));
        assertThat(Files.readString(written, StandardCharsets.UTF_8)).isEqualTo(writer.render(exampleResults()));
    }

    @Test
    void writeLeavesNoTemporaryFileBehind(@TempDir Path out) throws IOException {
        writer.write(out, exampleResults());

        try (var files = Files.list(out)) {
            assertThat(files.map(path -> path.getFileName().toString())).containsExactly("results.json");
        }
    }

    @Test
    void writeReplacesAPreviousResultsFile(@TempDir Path out) throws IOException {
        Files.writeString(out.resolve("results.json"), "stale");

        writer.write(out, exampleResults());

        assertThat(Files.readString(out.resolve("results.json"))).contains("sandbox.runner.results/v1");
    }

    @Test
    void writeReplacesADirectoryPlantedAtTheFilePathWithoutTouchingWhatALinkInsideItPointsTo(@TempDir Path out)
            throws IOException {
        // The student's code runs with the same user id as the runner and can write in the output directory. A
        // directory named results.json made the final move fail with "Is a directory", the runner ended with code 1
        // and the agent took it for an infrastructure failure it could provoke at will.
        Assumptions.assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        Path outputDir = out.resolve("results");
        Files.createDirectories(outputDir.resolve("results.json/nested/deeper"));
        Files.writeString(outputDir.resolve("results.json/nested/deeper/file.txt"), "x");
        Path victim = out.resolve("victim.txt");
        Files.writeString(victim, "do not touch");
        Files.createSymbolicLink(outputDir.resolve("results.json/nested/link"), victim);
        Path folder = out.resolve("victim-folder");
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("keep.txt"), "keep");
        Files.createSymbolicLink(outputDir.resolve("results.json/folder-link"), folder);

        Path written = writer.write(outputDir, exampleResults());

        assertThat(Files.isRegularFile(written, java.nio.file.LinkOption.NOFOLLOW_LINKS)).isTrue();
        assertThat(Files.readString(written, StandardCharsets.UTF_8)).startsWith("{\"schema\"");
        assertThat(Files.readString(victim)).isEqualTo("do not touch");
        assertThat(folder.resolve("keep.txt")).hasContent("keep");
    }

    @Test
    void writeReplacesAReadOnlyDirectoryPlantedAtTheFilePathWithoutTouchingWhatALinkInsideItPointsTo(@TempDir Path out)
            throws IOException {
        Assumptions.assumeTrue(FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
        Path outputDir = out.resolve("results");
        Path deeper = outputDir.resolve("results.json/nested/deeper");
        Files.createDirectories(deeper);
        Path file = deeper.resolve("file.txt");
        Files.writeString(file, "x");
        Path victim = out.resolve("victim.txt");
        Files.writeString(victim, "do not touch");
        Files.createSymbolicLink(outputDir.resolve("results.json/nested/link"), victim);

        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("r--r--r--"));
        Files.setPosixFilePermissions(deeper, PosixFilePermissions.fromString("r-xr-xr-x"));
        Files.setPosixFilePermissions(outputDir.resolve("results.json/nested"), PosixFilePermissions.fromString("r-xr-xr-x"));
        Files.setPosixFilePermissions(outputDir.resolve("results.json"), PosixFilePermissions.fromString("r-xr-xr-x"));

        Path written = writer.write(outputDir, exampleResults());

        assertThat(Files.isRegularFile(written, java.nio.file.LinkOption.NOFOLLOW_LINKS)).isTrue();
        assertThat(Files.readString(written, StandardCharsets.UTF_8)).startsWith("{\"schema\"");
        assertThat(Files.readString(victim)).isEqualTo("do not touch");
    }

    @Test
    void writeReplacesASymbolicLinkAtTheFilePathInsteadOfFollowingIt(@TempDir Path out) throws IOException {
        Path victim = Files.writeString(out.resolve("victim.txt"), "untouched");
        Path outputDir = Files.createDirectory(out.resolve("output"));
        try {
            Files.createSymbolicLink(outputDir.resolve("results.json"), victim);
        } catch (UnsupportedOperationException | IOException e) {
            Assumptions.abort("this system does not allow creating symbolic links: " + e.getMessage());
        }

        writer.write(outputDir, exampleResults());

        assertThat(victim).hasContent("untouched");
        assertThat(Files.isSymbolicLink(outputDir.resolve("results.json"))).isFalse();
        assertThat(outputDir.resolve("results.json")).hasContent(writer.render(exampleResults()));
    }

    @Test
    void theWrittenFileCanBeReadByTheAgentRunningAsAnotherUser(@TempDir Path out) throws IOException {
        Assumptions.assumeTrue(
                FileSystems.getDefault().supportedFileAttributeViews().contains("posix"),
                "POSIX permissions are not available on this file system");

        Path written = writer.write(out, exampleResults());

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(written))).isEqualTo("rw-r--r--");
    }

    @Test
    void writeCreatesAMissingOutputDirectory(@TempDir Path out) throws IOException {
        Path nested = out.resolve("deep").resolve("out");

        writer.write(nested, exampleResults());

        assertThat(nested.resolve("results.json")).isRegularFile();
    }

    @Test
    void writeRefusesAnOutputPathThatIsAFile(@TempDir Path out) throws IOException {
        Path file = Files.writeString(out.resolve("not-a-directory"), "x");

        assertThatThrownBy(() -> writer.write(file, exampleResults())).isInstanceOf(IOException.class);
    }
}
