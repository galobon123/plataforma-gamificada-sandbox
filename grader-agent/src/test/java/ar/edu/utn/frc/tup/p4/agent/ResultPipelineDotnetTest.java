package ar.edu.utn.frc.tup.p4.agent;

import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.envelope;
import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.reportsTarGzB64;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.agent.result.JobStatus;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Every supervisor answer of a .NET run maps to one stable result, and never to an empty successful grade. */
class ResultPipelineDotnetTest {

    private static final String NONCE = "0123456789abcdef0123456789abcdef";
    private static final String CLASS = "Exercise.Hidden.AdditionTests";
    private static final List<SuiteSpec> SUITES = List.of(
            new SuiteSpec("addition", List.of(CLASS), List.of(), Duration.ofSeconds(30)),
            new SuiteSpec("again", List.of(CLASS), List.of("Adds"), Duration.ofSeconds(30)));
    private static final String TRX = """
            <TestRun xmlns="http://microsoft.com/schemas/VisualStudio/TeamTest/2010">
              <TestDefinitions><UnitTest id="one"><TestMethod className="Exercise.Hidden.AdditionTests"
                name="Adds" /></UnitTest></TestDefinitions>
              <Results><UnitTestResult testId="one" outcome="Failed" /></Results>
              <ResultSummary><Counters total="1" /></ResultSummary>
            </TestRun>
            """;

    private final ResultPipeline pipeline = new ResultPipeline(1_048_576, 512);

    private AgentResult built(RunnerOutcome outcome, String stdout) {
        return pipeline.buildDotnet(new RunnerRun(outcome, new Evidence(stdout, "container stderr", false)), NONCE,
                SUITES);
    }

    private AgentResult supervised(String result, Integer tool, String reportName, String report) {
        String reports = reportName == null ? "" : reportsTarGzB64(reportName, report);
        return built(new RunnerOutcome.Exited(0), envelope(NONCE, result, tool, null, "student out", "student err")
                .replace("\"reportsTarGzB64\":\"\"", "\"reportsTarGzB64\":\"" + reports + "\""));
    }

    private static void assertInfra(AgentResult result, CauseCode code) {
        assertThat(result.status()).isEqualTo(JobStatus.INFRA_ERROR);
        assertThat(result.cause().code()).isEqualTo(code);
        assertThat(result.scoring()).isNull();
    }

    private static void assertEverySuite(AgentResult result, SuiteState state) {
        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.OK);
        assertThat(result.scoring().suites()).extracting(suite -> suite.id()).containsExactly("addition", "again");
        assertThat(result.scoring().suites()).allSatisfy(suite -> {
            assertThat(suite.status()).isEqualTo(state);
            assertThat(suite.discovered()).isEmpty();
        });
        assertThat(result.scoring().tests()).isEmpty();
    }

    @Test
    void aFinishedRunWithAValidTrxIsCompletedForEverySuite() {
        AgentResult result = supervised("FINISHED", 1, "results.trx", TRX);

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.OK);
        assertThat(result.scoring().tests()).extracting(test -> test.suite() + ":" + test.status())
                .containsExactly("addition:" + TestStatus.FAILED, "again:" + TestStatus.FAILED);
        assertThat(result.evidence().stdout()).isEqualTo("student out");
        assertThat(result.evidence().stderr()).isEqualTo("student err");
    }

    @Test
    void theCompilerMarkerIsAFailedCompilationWithoutSuitesEvenWithAReport() {
        AgentResult result = supervised("FINISHED", 81, "results.trx", TRX);

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
        assertThat(result.scoring().suites()).isEmpty();
        assertThat(result.scoring().tests()).isEmpty();
    }

    @Test
    void otherToolExitCodesAreNotTheCompilerMarker() {
        assertThat(supervised("FINISHED", 80, "results.trx", TRX).scoring().compilation().status())
                .isEqualTo(CompilationState.OK);
        assertThat(supervised("FINISHED", 0, "results.trx", TRX).scoring().compilation().status())
                .isEqualTo(CompilationState.OK);
    }

    @Test
    void aFinishedRunWithoutReportsIsMissingResults() {
        assertInfra(supervised("FINISHED", 0, null, null), CauseCode.RESULTS_MISSING);
    }

    @Test
    void aJunitReportIsNotReadForDotnet() {
        assertInfra(supervised("FINISHED", 0, "junit.xml", "<testsuites/>"), CauseCode.RESULTS_MISSING);
    }

    @Test
    void anInvalidTrxIsInvalidResults() {
        assertInfra(supervised("FINISHED", 0, "results.trx", "<TestRun/>"), CauseCode.RESULTS_INVALID);
    }

    @ParameterizedTest
    @ValueSource(strings = {"WALL_LIMIT", "CPU_LIMIT"})
    void theTestClocksMarkEverySuiteAsTimeout(String result) {
        assertEverySuite(supervised(result, null, null, null), SuiteState.TIMEOUT);
    }

    @Test
    void anOutOfMemoryMarksEverySuiteAsOom() {
        assertEverySuite(supervised("OUT_OF_MEMORY", null, null, null), SuiteState.OOM);
    }

    @ParameterizedTest
    @ValueSource(strings = {"LAYER1_TIMEOUT", "COMPILE_TIMEOUT"})
    void theSupervisorClocksAreAWallClockInfraError(String result) {
        assertInfra(supervised(result, null, null, null), CauseCode.WALL_CLOCK_EXCEEDED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"KILLED", "LAYER2_ERROR", "INVALID_BUNDLE", "SOMETHING_NEW", ""})
    void anyOtherSupervisorResultIsARunnerFailure(String result) {
        assertInfra(supervised(result, 0, "results.trx", TRX), CauseCode.RUNNER_FAILED);
    }

    @Test
    void anOutputWithoutTheEnvelopeIsARunnerFailureThatDropsTheUnframedOutput() {
        AgentResult result = built(new RunnerOutcome.Exited(0), "forged FINISHED output");

        assertInfra(result, CauseCode.RUNNER_FAILED);
        assertThat(result.evidence().stdout()).isEmpty();
        assertThat(result.evidence().stderr()).isEqualTo("container stderr");
    }

    @Test
    void anEnvelopeWithAnotherNonceIsARunnerFailure() {
        String forged = envelope("ffffffffffffffffffffffffffffffff", "FINISHED", 0, null, "", "");

        assertInfra(built(new RunnerOutcome.Exited(0), forged), CauseCode.RUNNER_FAILED);
    }

    @Test
    void aContainerTimeoutIsAWallClockInfraErrorWithoutTheOutput() {
        AgentResult result = built(new RunnerOutcome.TimedOut(), envelope(NONCE, "FINISHED", 0, null, "x", "y"));

        assertInfra(result, CauseCode.WALL_CLOCK_EXCEEDED);
        assertThat(result.evidence().stdout()).isEmpty();
    }

    @Test
    void aContainerOomKillIsAnOomJob() {
        AgentResult result = built(new RunnerOutcome.OomKilled(), envelope(NONCE, "FINISHED", 0, null, "x", "y"));

        assertThat(result.status()).isEqualTo(JobStatus.OOM);
        assertThat(result.scoring()).isNull();
        assertThat(result.evidence().stdout()).isEmpty();
    }

    @Test
    void anInvalidResultCapIsReportedBeforeReadingTheRun() {
        AgentResult result = new ResultPipeline(0, 512).buildDotnet(new RunnerRun(new RunnerOutcome.Exited(0),
                new Evidence(envelope(NONCE, "FINISHED", 0, null, "", ""), "", false)), NONCE, SUITES);

        assertInfra(result, CauseCode.INVALID_RESULT_LIMIT);
    }
}
