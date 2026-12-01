package ar.edu.utn.frc.tup.p4.runner.result;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Names and tags come from the code of the student, so {@code results.json} must stay one parseable document whatever
 * characters they carry, and the schema must follow the metrics that are really there.
 */
class ResultsJsonWriterHostileInputTest {

    private static final JsonMapper PARSER = JsonMapper.builder().build();

    private final ResultsJsonWriter writer = new ResultsJsonWriter();

    private static RunnerResults withTags(List<String> tags) {
        TestId test = new TestId("p.T", "m");
        return new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("s", SuiteStatus.COMPLETED, List.of(test))),
                List.of(new Invocation("s", test, tags, InvocationStatus.PASSED)));
    }

    private static List<String> tagsOf(JsonNode root) {
        List<String> tags = new ArrayList<>();
        root.get("invocations").get(0).get("tags").forEach(tag -> tags.add(tag.asString()));
        return tags;
    }

    @Test
    void everyControlCharacterAndLineSeparatorSurvivesWithoutBreakingTheDocument() {
        StringBuilder controls = new StringBuilder();
        for (char c = 0; c < 0x20; c++) {
            controls.append(c);
        }
        List<String> tags = List.of(controls.toString(), "\u007f\u0085   ﻿", "\\u0022 \"} ,{\"x\":");

        String json = writer.render(withTags(tags));

        assertThat(tagsOf(PARSER.readTree(json))).isEqualTo(tags);
        assertThat(json).doesNotContain("\n").doesNotContain("\r").doesNotContain("\u0000");
    }

    @Test
    void emojiAndSupplementaryCharactersRoundTripThroughTheFileOnDisk(@TempDir Path out) throws Exception {
        List<String> tags = List.of("😀 smile", "𝔸 math", "ñandú");

        byte[] bytes = Files.readAllBytes(writer.write(out, withTags(tags)));

        assertThat(tagsOf(PARSER.readTree(bytes))).isEqualTo(tags);
        assertThat(new ResultsJsonReader().parse(bytes).invocations().get(0).tags()).isEqualTo(tags);
    }

    @Test
    void aLoneSurrogateDoesNotMakeTheFileUnreadable(@TempDir Path out) throws Exception {
        byte[] bytes = Files.readAllBytes(writer.write(out, withTags(List.of("broken\uD800tail"))));

        assertThat(PARSER.readTree(bytes).get("invocations")).hasSize(1);
        assertThat(new ResultsJsonReader().parse(bytes).invocations()).hasSize(1);
    }

    @Test
    void aVeryLongTagIsWrittenWholeAndParsesBack() {
        String huge = "x".repeat(1_000_000);

        String json = writer.render(withTags(List.of(huge)));

        assertThat(tagsOf(PARSER.readTree(json))).containsExactly(huge);
    }

    @Test
    void hostileClassMethodAndSuiteNamesCannotInjectKeys() {
        TestId evil = new TestId("a.B\",\"status\":\"PASSED", "m\"},{\"suite\":\"x");
        RunnerResults results = new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("s\"}", SuiteStatus.COMPLETED, List.of(evil))),
                List.of(new Invocation("s\"}", evil, List.of(), InvocationStatus.FAILED)));

        JsonNode root = PARSER.readTree(writer.render(results));

        assertThat(root.get("invocations")).hasSize(1);
        JsonNode invocation = root.get("invocations").get(0);
        assertThat(invocation.get("status").asString()).isEqualTo("FAILED");
        assertThat(invocation.get("class_name").asString()).isEqualTo(evil.className());
        assertThat(invocation.get("method_name").asString()).isEqualTo(evil.methodName());
    }

    @Test
    void oneSuiteWithMetricsMakesTheWholeFileV2AndTheOthersReportZero() {
        TestId test = new TestId("p.T", "m");
        RunnerResults results = new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("measured", SuiteStatus.TIMEOUT, List.of(test), null, 700L),
                        new SuiteResult("plain", SuiteStatus.COMPLETED, List.of())),
                List.of());

        JsonNode root = PARSER.readTree(writer.render(results));

        assertThat(root.get("schema").asString()).isEqualTo(ResultsJsonWriter.SCHEMA_V2);
        JsonNode measured = root.get("suites").get(0);
        assertThat(measured.get("wall_ms").asLong()).isEqualTo(700L);
        assertThat(measured.get("cpu_stall_ms").asLong()).isZero();
        JsonNode plain = root.get("suites").get(1);
        assertThat(plain.get("wall_ms").asLong()).isZero();
        assertThat(plain.get("cpu_stall_ms").asLong()).isZero();
    }

    @Test
    void withoutAnyMetricTheFileStaysV1SoOlderReadersKeepWorking() {
        TestId test = new TestId("p.T", "m");
        RunnerResults results = new RunnerResults(
                CompilationStatus.OK,
                List.of(new SuiteResult("plain", SuiteStatus.COMPLETED, List.of(), null, null)),
                List.of());

        JsonNode root = PARSER.readTree(writer.render(results));

        assertThat(root.get("schema").asString()).isEqualTo(ResultsJsonWriter.SCHEMA_V1);
        assertThat(root.get("suites").get(0).has("wall_ms")).isFalse();
        assertThat(root.get("suites").get(0).has("cpu_stall_ms")).isFalse();
    }
}
