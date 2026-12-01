package ar.edu.utn.frc.tup.p4.agent;

import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.envelope;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.agent.result.CompilationState;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.agent.result.JobStatus;
import ar.edu.utn.frc.tup.p4.agent.result.SuiteState;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The tool exit codes the web runner leaves, mapped without a new wire cause code. */
class DotnetResultsTest {

    private static final String NONCE = "0123456789abcdef0123456789abcdef";
    private static final List<SuiteSpec> SUITES = List.of(
            new SuiteSpec("api", List.of("Exercise.Hidden.HealthTests"), List.of(), Duration.ofSeconds(30)));

    private static AgentResult finished(int toolExitCode, String stdout) {
        RunnerRun run = new RunnerRun(new RunnerOutcome.Exited(0), new Evidence(
                envelope(NONCE, "FINISHED", toolExitCode, null, stdout, ""), "", false));
        return new DotnetResults().build(run, NONCE, SUITES);
    }

    @Test
    void aServiceThatNeverBecomesReadyIsAScoredTimeoutOfEverySuite() {
        AgentResult result = finished(82, "service log tail");

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.OK);
        assertThat(result.scoring().suites()).singleElement().satisfies(suite -> {
            assertThat(suite.id()).isEqualTo("api");
            assertThat(suite.status()).isEqualTo(SuiteState.TIMEOUT);
        });
        assertThat(result.scoring().tests()).isEmpty();
        assertThat(result.evidence().stdout()).isEqualTo("service log tail");
    }

    @Test
    void aServiceThatExitsBeforeBeingReadyIsAScoredStartupFailureNotAnInfraError() {
        AgentResult result = finished(83, "boom");

        assertThat(result.status()).isEqualTo(JobStatus.COMPLETED);
        assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
        assertThat(result.scoring().compilation().reason()).contains("exited before it was ready");
    }

    private static AgentResult web(int toolExitCode, int surviving) {
        RunnerRun run = new RunnerRun(new RunnerOutcome.Exited(0), new Evidence(
                envelope(NONCE, "FINISHED", toolExitCode, null, "tail", "", surviving), "", false));
        return new DotnetResults().build(run, NONCE, SUITES, true);
    }

    @Test
    void aWebRunWithSurvivingProcessesIsAnUntrustedInfraErrorWhateverTheVerdict() {
        for (int toolExitCode : new int[] {0, 81, 82, 83}) {
            AgentResult result = web(toolExitCode, 1);

            assertThat(result.status()).isEqualTo(JobStatus.INFRA_ERROR);
            assertThat(result.scoring()).isNull();
            assertThat(result.cause().code()).isEqualTo(CauseCode.SERVICE_PROCESS_SURVIVED);
            assertThat(result.evidence().stdout()).isEqualTo("tail");
        }
    }

    @Test
    void aWebRunWithoutSurvivorsKeepsItsVerdict() {
        assertThat(web(82, 0).status()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void aConsoleRunKeepsIgnoringSurvivors() {
        RunnerRun run = new RunnerRun(new RunnerOutcome.Exited(0), new Evidence(
                envelope(NONCE, "FINISHED", 81, null, "", "", 3), "", false));

        assertThat(new DotnetResults().build(run, NONCE, SUITES).status()).isEqualTo(JobStatus.COMPLETED);
    }

    @Test
    void compilationFailureKeepsItsOwnMessage() {
        AgentResult result = finished(81, "");

        assertThat(result.scoring().compilation().status()).isEqualTo(CompilationState.FAILED);
        assertThat(result.scoring().compilation().reason()).isEqualTo("C# compilation failed");
    }
}
