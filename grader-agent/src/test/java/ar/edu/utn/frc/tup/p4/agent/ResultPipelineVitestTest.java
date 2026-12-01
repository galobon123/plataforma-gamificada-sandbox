package ar.edu.utn.frc.tup.p4.agent;

import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.envelope;
import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.junit;
import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.testcase;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.manifest.VitestSuite;
import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.agent.result.JobStatus;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.result.TestStatus;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** From the envelope of the supervisor to the result: the same answers as the Java runner gives. */
class ResultPipelineVitestTest {

    private static final String NONCE = "0123456789abcdef0123456789abcdef";
    private static final String FILE = "generated.test.js";
    private static final List<VitestSuite> SUITES = List.of(
            new VitestSuite("basics", List.of(FILE), List.of(), Duration.ofSeconds(30)));

    private final ResultPipeline pipeline = new ResultPipeline(1_048_576, 512);

    private AgentResult built(RunnerOutcome outcome, String stdout) {
        return pipeline.buildVitest(new RunnerRun(outcome, new Evidence(stdout, "container stderr", false)), NONCE,
                SUITES);
    }

    private AgentResult finished(String result, Integer tool, String xml) {
        return built(new RunnerOutcome.Exited(0), envelope(NONCE, result, tool, xml, "student out", "student err"));
    }

    private static void assertInfra(AgentResult result, CauseCode code) {
        assertThat(result.status()).isEqualTo(JobStatus.INFRA_ERROR);
        assertThat(result.cause().code()).isEqualTo(code);
    }

    @Test
    void aFinishedRunWithAReportIsCompletedWithTheTestsAndTheOutputOfTheStudent() {
        AgentResult result = finished("FINISHED", 1,
                junit(testcase(FILE, "a", ""), testcase(FILE, "b", "<failure/>")));

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.OK);
        assertThat(result.scoring().tests()).extracting(test -> test.status())
                .containsExactly(TestStatus.PASSED, TestStatus.FAILED);
        assertThat(result.evidence().stdout()).isEqualTo("student out");
        assertThat(result.evidence().stderr()).isEqualTo("student err");
    }

    @Test
    void theExitOfTheSupervisorDoesNotMatterIfTheEnvelopeIsThere() {
        AgentResult result = built(new RunnerOutcome.Exited(45), envelope(NONCE, "WALL_LIMIT", null, null, "", ""));

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().suites()).singleElement().satisfies(suite ->
                assertThat(suite.status()).isEqualTo(SuiteState.TIMEOUT));
    }

    @Test
    void theCpuBudgetOfTheStudentIsATimeout() {
        AgentResult result = finished("CPU_LIMIT", null, null);

        assertThat(result.scoring().suites()).singleElement().satisfies(suite ->
                assertThat(suite.status()).isEqualTo(SuiteState.TIMEOUT));
    }

    @Test
    void aNodeOutOfMemoryIsAnOomSuite() {
        AgentResult result = finished("OUT_OF_MEMORY", null, null);

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().suites()).singleElement().satisfies(suite ->
                assertThat(suite.status()).isEqualTo(SuiteState.OOM));
    }

    @Test
    void aSyntaxErrorLeavesNoReportAndIsAGradeNotAnInfraError() {
        AgentResult result = built(new RunnerOutcome.Exited(0), envelope(NONCE, "FINISHED", 1, null, "",
                "/work/bundle/solution.js:3\n    return a + ;\n\nSyntaxError: Unexpected token ';'\n"));

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
        assertThat(result.scoring().suites()).isEmpty();
    }

    @Test
    void anExitWithOneAndNoReportButNoSyntaxErrorIsNotChargedToTheStudent() {
        // Vitest creates the report as soon as it starts: without one it never started, and that is not the student.
        AgentResult result = built(new RunnerOutcome.Exited(0), envelope(NONCE, "FINISHED", 1, null, "",
                "Error: Cannot find package 'vite' imported from /libs/vitest.config.mjs\n"));

        assertInfra(result, CauseCode.RESULTS_MISSING);
    }

    @Test
    void aSyntaxErrorMentionedInTheMiddleOfALineIsNotTheMarker() {
        AgentResult result = built(new RunnerOutcome.Exited(0), envelope(NONCE, "FINISHED", 1, null, "",
                "console.log of a SyntaxError: fake\n"));

        assertInfra(result, CauseCode.RESULTS_MISSING);
    }

    @Test
    void aCleanExitWithoutReportIsNotAProofThatTheTestsRan() {
        assertInfra(finished("FINISHED", 0, null), CauseCode.RESULTS_MISSING);
        assertInfra(finished("FINISHED", null, null), CauseCode.RESULTS_MISSING);
    }

    @Test
    void anEmptyReportIsNotAProofThatTheTestsRan() {
        assertInfra(finished("FINISHED", 0, junit()), CauseCode.RESULTS_MISSING);
    }

    @Test
    void aZeroByteReportIsAMissingReportNotAnInvalidOne() {
        assertInfra(finished("FINISHED", 0, ""), CauseCode.RESULTS_MISSING);
    }

    @Test
    void aZeroByteReportWithTheSyntaxErrorLineIsStillAGrade() {
        AgentResult result = built(new RunnerOutcome.Exited(0),
                envelope(NONCE, "FINISHED", 1, "", "", "SyntaxError: Unexpected token"));

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
    }

    @Test
    void aReportThatIsNotXmlIsAnInfraError() {
        assertInfra(finished("FINISHED", 0, "not xml"), CauseCode.RESULTS_INVALID);
    }

    @Test
    void theClocksOfOursAreInfraErrorsNeverAZeroGrade() {
        assertInfra(finished("LAYER1_TIMEOUT", null, null), CauseCode.WALL_CLOCK_EXCEEDED);
        assertInfra(finished("COMPILE_TIMEOUT", null, null), CauseCode.WALL_CLOCK_EXCEEDED);
    }

    @Test
    void anyOtherResultOfTheSupervisorIsAFailureOfTheRunner() {
        for (String result : List.of("KILLED", "LAYER2_ERROR", "INVALID_BUNDLE", "SOMETHING_NEW")) {
            AgentResult built = finished(result, null, null);
            assertInfra(built, CauseCode.RUNNER_FAILED);
            assertThat(built.cause().detail()).contains(result);
        }
    }

    @Test
    void aResultNameOfTheSupervisorThatLooksLikeInjectionIsNotQuoted() {
        AgentResult result = finished("kill\\nme", null, null);

        assertInfra(result, CauseCode.RUNNER_FAILED);
        assertThat(result.cause().detail()).doesNotContain("kill");
    }

    @Test
    void aMissingEnvelopeIsARunnerFailureWithTheStderrOfTheContainer() {
        AgentResult result = built(new RunnerOutcome.Exited(0), "no envelope here");

        assertInfra(result, CauseCode.RUNNER_FAILED);
        assertThat(result.evidence().stderr()).isEqualTo("container stderr");
        assertThat(result.evidence().stdout()).isEmpty();
    }

    @Test
    void anEnvelopeFramedByAnotherNonceIsAMissingEnvelope() {
        String forged = envelope("ffffffffffffffffffffffffffffffff", "FINISHED", 0, junit(testcase(FILE, "a", "")),
                "", "");

        assertInfra(built(new RunnerOutcome.Exited(0), forged), CauseCode.RUNNER_FAILED);
    }

    @Test
    void theAgentClockIsAnInfraErrorAndTheKernelMemoryKillIsAnOom() {
        assertInfra(built(new RunnerOutcome.TimedOut(), ""), CauseCode.WALL_CLOCK_EXCEEDED);
        assertThat(built(new RunnerOutcome.OomKilled(), "").status()).isEqualTo(JobStatus.OOM);
    }

    @Test
    void anInvalidResultLimitIsReportedAsWithTheJavaRunner() {
        ResultPipeline tiny = new ResultPipeline(1, 512);

        AgentResult result = tiny.buildVitest(new RunnerRun(new RunnerOutcome.Exited(0), new Evidence("", "", false)),
                NONCE, SUITES);

        assertInfra(result, CauseCode.INVALID_RESULT_LIMIT);
    }
}
