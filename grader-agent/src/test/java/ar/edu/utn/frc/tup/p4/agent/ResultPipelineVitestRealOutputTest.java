package ar.edu.utn.frc.tup.p4.agent;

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
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The agent against the output of the real {@code node22-vitest} image: each file of {@code src/test/resources/vitest}
 * is the standard output of the container (the {@code sandbox.layer1/v3} envelope) captured by running the real
 * supervisor and {@code runner.sh} with the production flags, with the nonce below. See the README of that folder.
 */
class ResultPipelineVitestRealOutputTest {

    private static final String NONCE = "0123456789abcdef0123456789abcdef";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private final ResultPipeline pipeline = new ResultPipeline(1_048_576, 512);

    private static String captured(String name) throws IOException {
        try (InputStream in = ResultPipelineVitestRealOutputTest.class.getResourceAsStream("/vitest/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private AgentResult graded(String capture, VitestSuite... suites) throws IOException {
        return pipeline.buildVitest(new RunnerRun(new RunnerOutcome.Exited(0),
                new Evidence(captured(capture), "", false)), NONCE, List.of(suites));
    }

    private static VitestSuite wholeFile(String id, String file) {
        return new VitestSuite(id, List.of(file), List.of(), TIMEOUT);
    }

    @Test
    void aRunWithPassingFailingAndSkippedTestsIsCompletedAndGradesEachOne() throws IOException {
        AgentResult result = graded("envelope-mixed.txt", wholeFile("root", "generated.test.js"),
                wholeFile("nested", "tests/other.spec.js"));

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.OK);
        assertThat(result.scoring().suites()).extracting(suite -> suite.status())
                .containsExactly(SuiteState.COMPLETED, SuiteState.COMPLETED);
        assertThat(result.scoring().tests()).extracting(test -> test.status()).containsExactly(
                TestStatus.PASSED, TestStatus.FAILED, TestStatus.PASSED, TestStatus.SKIPPED, TestStatus.PASSED,
                TestStatus.PASSED, TestStatus.PASSED);
        // The output the professor sees is the one of the student, decoded from the envelope.
        assertThat(result.evidence().stdout()).contains("RUN  v3.2.7").contains("math > breaks on purpose");
        assertThat(result.evidence().stderr()).contains("AssertionError");
    }

    @Test
    void aSyntaxErrorOfTheFirstPhaseIsAGradeAndNotAnInfrastructureFailure() throws IOException {
        AgentResult result = graded("envelope-syntax-error.txt", wholeFile("root", "solution.test.js"));

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
        assertThat(result.evidence().stderr()).contains("SyntaxError: Unexpected token ';'");
    }

    @Test
    void aRunWithoutTestFilesIsNotChargedToTheStudent() throws IOException {
        // Vitest writes an empty report and exits 1: nothing proves the tests ran.
        AgentResult result = graded("envelope-no-test-files.txt", wholeFile("root", "generated.test.js"));

        assertThat(result.status()).isEqualTo(JobStatus.INFRA_ERROR);
        assertThat(result.cause().code()).isEqualTo(CauseCode.RESULTS_MISSING);
    }

    @Test
    void aTestFileThatCannotBeImportedIsOneFailedTestNamedLikeTheFile() throws IOException {
        // Vitest reports the file itself as the failed test; a suite that names tests finds none of them.
        AgentResult whole = graded("envelope-broken-import.txt", wholeFile("root", "generated.test.js"));
        AgentResult named = graded("envelope-broken-import.txt",
                new VitestSuite("named", List.of("generated.test.js"), List.of("never > runs"), TIMEOUT));

        assertThat(whole.scoring().tests()).singleElement().satisfies(test -> {
            assertThat(test.test().methodName()).isEqualTo("generated.test.js");
            assertThat(test.status()).isEqualTo(TestStatus.FAILED);
        });
        assertThat(named.scoring().suites()).singleElement().satisfies(suite ->
                assertThat(suite.status()).isEqualTo(SuiteState.ERROR));
    }
}
