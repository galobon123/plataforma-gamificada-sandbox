package ar.edu.utn.frc.tup.p4.agent;

import static ar.edu.utn.frc.tup.p4.agent.run.SupervisedFixtures.envelope;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.p4.agent.result.AgentResult;
import ar.edu.utn.frc.tup.p4.agent.result.CauseCode;
import ar.edu.utn.frc.tup.p4.agent.result.Evidence;
import ar.edu.utn.frc.tup.p4.agent.result.JobStatus;
import ar.edu.utn.frc.tup.p4.agent.run.RunnerRun;
import ar.edu.utn.frc.tup.p4.runner.suites.SuiteSpec;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The INFRA_ERROR detail of a Spring run whose report cannot be graded. */
class JavaWebResultsTest {

    private static final String NONCE = "0123456789abcdef0123456789abcdef";
    private static final String GENERIC = "the Spring execution did not produce valid grading evidence";
    private static final List<SuiteSpec> SUITES = List.of(new SuiteSpec("api",
            List.of("ar.edu.utn.hidden.StudentPrefixHiddenTest"), List.of(), Duration.ofSeconds(30)));
    private static final String VISIBLE_ONLY = """
            <testsuite name="s">
              <testcase name="visible" classname="ar.edu.utn.student.StudentServiceVisibleTest"/>
            </testsuite>
            """;

    private static AgentResult finished(String junitXml) {
        RunnerRun run = new RunnerRun(new RunnerOutcome.Exited(0), new Evidence(
                envelope(NONCE, "FINISHED", 0, junitXml, "", ""), "", false));
        return new JavaWebResults().build(run, NONCE, SUITES);
    }

    @Test
    void aHiddenClassThatNeverRanNamesTheSuiteAndTheClassInTheCause() {
        AgentResult result = finished(VISIBLE_ONLY);

        assertThat(result.status()).isEqualTo(JobStatus.INFRA_ERROR);
        assertThat(result.cause().code()).isEqualTo(CauseCode.RESULTS_INVALID);
        assertThat(result.cause().detail())
                .isEqualTo("suite 'api' selects tests the run did not report: ar.edu.utn.hidden.StudentPrefixHiddenTest");
    }

    @Test
    void aMalformedReportKeepsTheGenericDetail() {
        AgentResult result = finished("not xml");

        assertThat(result.status()).isEqualTo(JobStatus.INFRA_ERROR);
        assertThat(result.cause().code()).isEqualTo(CauseCode.RESULTS_INVALID);
        assertThat(result.cause().detail()).isEqualTo(GENERIC);
    }

    @Test
    void aRunWithoutReportKeepsTheGenericDetail() {
        AgentResult result = finished(null);

        assertThat(result.cause().code()).isEqualTo(CauseCode.RESULTS_MISSING);
        assertThat(result.cause().detail()).isEqualTo(GENERIC);
    }
}
