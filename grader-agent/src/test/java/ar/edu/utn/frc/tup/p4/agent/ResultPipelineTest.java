package ar.edu.utn.frc.tup.p4.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResultJson;
import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.agent.result.JobStatus;
import ar.edu.utn.frc.tup.p4.agent.result.ResultBudget;
import ar.edu.utn.frc.tup.p4.runner.result.CompilationStatus;
import ar.edu.utn.frc.tup.p4.runner.result.Invocation;
import ar.edu.utn.frc.tup.p4.runner.result.InvocationStatus;
import ar.edu.utn.frc.tup.p4.runner.result.ResultsJsonWriter;
import ar.edu.utn.frc.tup.p4.runner.result.RunnerResults;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteResult;
import ar.edu.utn.frc.tup.p4.runner.result.SuiteStatus;
import ar.edu.utn.frc.tup.p4.runner.result.TestId;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/**
 * Every known failure ends in a result; the pipeline never throws for content
 * (D11).
 */
class ResultPipelineTest {

    private static final long CAP = 4096;
    private static final Evidence EVIDENCE = new Evidence("out", "err", false);

    private final ResultPipeline pipeline = new ResultPipeline(CAP, 0);

    private static String validJson() {
        TestId test = new TestId("p.T", "m");
        return new ResultsJsonWriter().render(new RunnerResults(CompilationStatus.OK,
                List.of(new SuiteResult("s", SuiteStatus.COMPLETED, List.of(test))),
                List.of(new Invocation("s", test, List.of(), InvocationStatus.PASSED))));
    }

    private static String timeoutJson(Long stallMs, Long wallMs) {
        TestId test = new TestId("p.T", "m");
        return new ResultsJsonWriter().render(new RunnerResults(CompilationStatus.OK,
                List.of(new SuiteResult("s", SuiteStatus.TIMEOUT, List.of(test), stallMs, wallMs)),
                List.of()));
    }

    private static void writeResults(Path dir, String content) throws IOException {
        Files.writeString(dir.resolve("results.json"), content, StandardCharsets.UTF_8);
    }

    private static void assertInfraError(AgentResult result, CauseCode code) {
        assertThat(result.status()).isEqualTo(JobStatus.INFRA_ERROR);
        assertThat(result.cause().code()).isEqualTo(code);
        assertThat(result.scoring()).isNull();
    }

    // The API reads the result of a composition job strictly: schema_version 2 at the root and every suite under
    // the component the manifest gave it. A version 1 manifest keeps the version 1 shape byte for byte.
    @Test
    void aCompositionJobReportsSchemaVersionTwoAndTheComponentOfEverySuite(@TempDir Path dir) throws IOException {
        writeResults(dir, validJson());

        String body = new String(AgentResultJson.render(new ResultPipeline(CAP, 0, Map.of("s", "api-a"))
                .build(new RunnerOutcome.Exited(0), dir, EVIDENCE)), StandardCharsets.UTF_8);

        assertThat(body).startsWith("{\"schema_version\":2,\"status\":\"COMPLETED\"")
                .contains("{\"id\":\"s\",\"status\":\"COMPLETED\",\"discovered\":[{\"class_name\":\"p.T\","
                        + "\"method_name\":\"m\"}],\"component_id\":\"api-a\"}");
    }

    @Test
    void aCompositionJobStoppedByTheMemoryLimitStillDeclaresSchemaVersionTwo(@TempDir Path dir) {
        AgentResult result = new ResultPipeline(CAP, 0, Map.of("s", "api-a"))
                .build(new RunnerOutcome.OomKilled(), dir, EVIDENCE);

        assertThat(result.status()).isEqualTo(JobStatus.OOM);
        assertThat(result.schemaVersion()).isEqualTo(2);
    }

    @Test
    void aVersionOneJobKeepsTheResultWithoutSchemaVersionOrComponents(@TempDir Path dir) throws IOException {
        writeResults(dir, validJson());

        String body = new String(AgentResultJson.render(pipeline.build(new RunnerOutcome.Exited(0), dir, EVIDENCE)),
                StandardCharsets.UTF_8);

        assertThat(body).doesNotContain("schema_version").doesNotContain("component_id");
    }

    @Test
    void aCleanExitWithAValidFileIsCompleted(@TempDir Path dir) throws IOException {
        writeResults(dir, validJson());

        AgentResult result = pipeline.build(new RunnerOutcome.Exited(0), dir, EVIDENCE);

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().tests()).hasSize(1);
        assertThat(result.evidence()).isEqualTo(EVIDENCE);
    }

    @Test
    void aContainerTimeoutIsInfraErrorWithoutReadingTheFile(@TempDir Path dir) throws IOException {
        writeResults(dir, validJson());

        AgentResult result = pipeline.build(new RunnerOutcome.TimedOut(), dir, EVIDENCE);

        assertInfraError(result, CauseCode.WALL_CLOCK_EXCEEDED);
        assertThat(result.cause().detail()).contains("container wall clock exceeded");
    }

    @Test
    void aSuiteTimeoutWithHighStallIsInfraErrorWallClockExceeded(@TempDir Path dir) throws IOException {
        writeResults(dir, timeoutJson(300L, 1000L));

        AgentResult result = pipeline.build(new RunnerOutcome.Exited(0), dir, EVIDENCE);

        assertInfraError(result, CauseCode.WALL_CLOCK_EXCEEDED);
        assertThat(result.cause().detail()).contains("suite s timed out with host CPU stall");
    }

    @Test
    void aSuiteTimeoutWithLowStallRemainsCompleted(@TempDir Path dir) throws IOException {
        writeResults(dir, timeoutJson(100L, 1000L));

        AgentResult result = pipeline.build(new RunnerOutcome.Exited(0), dir, EVIDENCE);

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void aSuiteTimeoutWithoutMetricsRemainsCompleted(@TempDir Path dir) throws IOException {
        writeResults(dir, timeoutJson(null, null));

        AgentResult result = pipeline.build(new RunnerOutcome.Exited(0), dir, EVIDENCE);

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void anOomKillIsOom(@TempDir Path dir) {
        assertThat(pipeline.build(new RunnerOutcome.OomKilled(), dir, EVIDENCE).status()).isEqualTo(JobStatus.OOM);
    }

    @Test
    void aNonZeroExitIsRunnerFailedWithTheCode(@TempDir Path dir) throws IOException {
        writeResults(dir, validJson());

        AgentResult result = pipeline.build(new RunnerOutcome.Exited(137), dir, EVIDENCE);

        assertInfraError(result, CauseCode.RUNNER_FAILED);
        assertThat(result.cause().detail()).contains("137");
    }

    @Test
    void aMissingFileIsResultsMissing(@TempDir Path dir) {
        assertInfraError(pipeline.build(new RunnerOutcome.Exited(0), dir, EVIDENCE), CauseCode.RESULTS_MISSING);
    }

    @Test
    @EnabledOnOs(OS.LINUX)
    void anOutputDirThatIsAFileIsResultsUnreadable(@TempDir Path dir) throws IOException {
        // stat of <file>/results.json fails with ENOTDIR, not ENOENT.
        Path notADirectory = Files.writeString(dir.resolve("plain-file"), "x");

        assertInfraError(pipeline.build(new RunnerOutcome.Exited(0), notADirectory, EVIDENCE),
                CauseCode.RESULTS_UNREADABLE);
    }

    @Test
    void anInvalidFileIsResultsInvalid(@TempDir Path dir) throws IOException {
        writeResults(dir, "{\"schema\":\"other\"}");

        assertInfraError(pipeline.build(new RunnerOutcome.Exited(0), dir, EVIDENCE), CauseCode.RESULTS_INVALID);
    }

    @Test
    void aDirectoryIsResultsNotRegularFile(@TempDir Path dir) throws IOException {
        Files.createDirectory(dir.resolve("results.json"));

        assertInfraError(pipeline.build(new RunnerOutcome.Exited(0), dir, EVIDENCE),
                CauseCode.RESULTS_NOT_REGULAR_FILE);
    }

    @Test
    void readCapIsFourTimesTheResultCap(@TempDir Path dir) throws IOException {
        String json = validJson();
        writeResults(dir, " ".repeat((int) (ResultPipeline.READ_FACTOR * CAP) - json.length()) + json);
        assertThat(pipeline.build(new RunnerOutcome.Exited(0), dir, EVIDENCE).status())
                .isEqualTo(JobStatus.COMPLETED);

        writeResults(dir, " ".repeat((int) (ResultPipeline.READ_FACTOR * CAP) - json.length() + 1) + json);
        assertInfraError(pipeline.build(new RunnerOutcome.Exited(0), dir, EVIDENCE), CauseCode.RESULTS_TOO_LARGE);
    }

    private static final int FLOOR_BUDGET = (int) ResultBudget.MIN_RESULT_BYTES - 1024;

    private AgentResult buildWithCap(Path dir, long cap) throws IOException {
        writeResults(dir, validJson());
        return new ResultPipeline(cap, 0).build(new RunnerOutcome.Exited(0), dir, EVIDENCE);
    }

    private static String manyTestsJson() {
        List<TestId> tests = IntStream.range(0, 60)
                .mapToObj(i -> new TestId("p.Suite" + i, "method" + "x".repeat(40) + i)).toList();
        return new ResultsJsonWriter().render(new RunnerResults(CompilationStatus.OK,
                List.of(new SuiteResult("s", SuiteStatus.COMPLETED, tests)),
                tests.stream().map(t -> new Invocation("s", t, List.of(), InvocationStatus.PASSED)).toList()));
    }

    @Test
    void theCapRangeIsInclusiveAtBothEnds(@TempDir Path dir) throws IOException {
        assertThat(buildWithCap(dir, ResultBudget.MAX_RESULT_BYTES).status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(buildWithCap(dir, ResultBudget.MIN_RESULT_BYTES).status()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void aCapAboveTheCeilingIsInvalidResultLimit(@TempDir Path dir) throws IOException {
        AgentResult result = buildWithCap(dir, ResultBudget.MAX_RESULT_BYTES + 1);

        assertInfraError(result, CauseCode.INVALID_RESULT_LIMIT);
        assertThat(result.evidence()).isNull();
        assertThat(result.cause().detail()).contains("2097153", "[4096, 2097152]");
    }

    @Test
    void aCapBelowTheFloorIsInvalidResultLimit(@TempDir Path dir) throws IOException {
        for (long cap : new long[] {4095, 100, 0, -1}) {
            AgentResult result = buildWithCap(dir, cap);

            assertInfraError(result, CauseCode.INVALID_RESULT_LIMIT);
            assertThat(result.evidence()).isNull();
        }
    }

    @Test
    void hugeCapDoesNotOverflowAndIsInvalidResultLimit(@TempDir Path dir) throws IOException {
        assertInfraError(buildWithCap(dir, Long.MAX_VALUE), CauseCode.INVALID_RESULT_LIMIT);
        assertInfraError(buildWithCap(dir, Long.MIN_VALUE), CauseCode.INVALID_RESULT_LIMIT);
    }

    @Test
    void theRangeCheckUsesTheRawCapNotTheBudget(@TempDir Path dir) throws IOException {
        writeResults(dir, validJson());

        AgentResult result = new ResultPipeline(ResultBudget.MIN_RESULT_BYTES, 1024)
                .build(new RunnerOutcome.Exited(0), dir, EVIDENCE);

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void aValidResultIsFittedToTheCapLessTheEnvelope(@TempDir Path dir) throws IOException {
        writeResults(dir, validJson());
        Evidence big = new Evidence("x".repeat(3500), "", false);

        AgentResult withoutEnvelope = new ResultPipeline(CAP, 0).build(new RunnerOutcome.Exited(0), dir, big);
        AgentResult withEnvelope = new ResultPipeline(CAP, 1024).build(new RunnerOutcome.Exited(0), dir, big);

        assertThat(AgentResultJson.render(withoutEnvelope).length).isGreaterThan(FLOOR_BUDGET);
        assertThat(withoutEnvelope.evidence().truncated()).isFalse();
        assertThat(withEnvelope.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(withEnvelope.evidence().truncated()).isTrue();
        assertThat(AgentResultJson.render(withEnvelope).length).isLessThanOrEqualTo(FLOOR_BUDGET);
    }

    @Test
    void atTheFloorUnfittableScoringIsResultTooLargeKeepingEvidence(@TempDir Path dir) throws IOException {
        writeResults(dir, manyTestsJson());

        AgentResult result = new ResultPipeline(ResultBudget.MIN_RESULT_BYTES, 1024)
                .build(new RunnerOutcome.Exited(0), dir, EVIDENCE);

        assertInfraError(result, CauseCode.RESULT_TOO_LARGE);
        assertThat(result.evidence()).isNotNull();
        assertThat(AgentResultJson.render(result).length).isLessThanOrEqualTo(FLOOR_BUDGET);
    }

    @Test
    void atTheFloorHugeTimeoutEvidenceFitsTheBudget(@TempDir Path dir) {
        Evidence huge = new Evidence("o".repeat(100_000), "e".repeat(100_000), false);

        AgentResult result = new ResultPipeline(ResultBudget.MIN_RESULT_BYTES, 1024)
                .build(new RunnerOutcome.TimedOut(), dir, huge);

        assertInfraError(result, CauseCode.WALL_CLOCK_EXCEEDED);
        assertThat(result.evidence().truncated()).isTrue();
        assertThat(AgentResultJson.render(result).length).isLessThanOrEqualTo(FLOOR_BUDGET);
    }

    @Test
    void theLargestEnvelopeAtTheFloorStillFitsABareErrorWithEvidence(@TempDir Path dir) throws IOException {
        writeResults(dir, manyTestsJson());

        AgentResult result = new ResultPipeline(ResultBudget.MIN_RESULT_BYTES, ResultBudget.MAX_ENVELOPE_BYTES)
                .build(new RunnerOutcome.Exited(0), dir, new Evidence("o".repeat(9000), "e", false));

        assertInfraError(result, CauseCode.RESULT_TOO_LARGE);
        assertThat(result.evidence()).isNotNull();
        assertThat(AgentResultJson.render(result).length)
                .isLessThanOrEqualTo((int) (ResultBudget.MIN_RESULT_BYTES - ResultBudget.MAX_ENVELOPE_BYTES));
    }

    @Test
    void theEnvelopeAllowanceIsValidatedByTheConstructor() {
        assertThat(new ResultPipeline(CAP, ResultBudget.MAX_ENVELOPE_BYTES)).isNotNull();
        assertThatThrownBy(() -> new ResultPipeline(CAP, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResultPipeline(CAP, ResultBudget.MAX_ENVELOPE_BYTES + 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static String rendered(AgentResult result) {
        return new String(AgentResultJson.render(result), StandardCharsets.UTF_8);
    }

    @Test
    void aCompletedResultWithoutEvidenceStillCarriesAnEvidenceObject(@TempDir Path dir) throws IOException {
        writeResults(dir, validJson());

        AgentResult result = pipeline.build(new RunnerOutcome.Exited(0), dir, null);

        assertThat(result.evidence()).isEqualTo(new Evidence("", "", false));
        assertThat(rendered(result)).contains("\"evidence\":{");
    }

    @Test
    void aTimeoutWithoutEvidenceStillCarriesAnEvidenceObject(@TempDir Path dir) {
        AgentResult result = pipeline.build(new RunnerOutcome.TimedOut(), dir, null);

        assertThat(result.evidence()).isNotNull();
        assertThat(rendered(result)).contains("\"evidence\":{");
    }

    @Test
    void anInfraErrorWithoutEvidenceStillCarriesAnEvidenceObject(@TempDir Path dir) {
        AgentResult result = pipeline.build(new RunnerOutcome.Exited(1), dir, null);

        assertInfraError(result, CauseCode.RUNNER_FAILED);
        assertThat(rendered(result)).contains("\"evidence\":{");
    }

    @Test
    void scoringAloneOverTheCapIsResultTooLargeKeepingTheEvidence(@TempDir Path dir) throws IOException {
        writeResults(dir, manyTestsJson());

        AgentResult result = pipeline.build(new RunnerOutcome.Exited(0), dir, EVIDENCE);

        assertInfraError(result, CauseCode.RESULT_TOO_LARGE);
        assertThat(result.evidence()).isNotNull();
        assertThat(rendered(result)).contains("\"evidence\":{");
        assertThat(AgentResultJson.render(result).length).isLessThanOrEqualTo((int) CAP);
    }
}
