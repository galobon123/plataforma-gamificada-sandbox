package ar.edu.utn.frc.tup.p4.executions.domain;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link GradingInputs} (issue #552).
 */
class GradingInputsTest {

    private static final String SHA = "abc1234567890abcdef1234567890abcdef1234";

    @Test
    void normalizesTheTestsRepositoryToLowerCase() {
        final GradingInputs inputs = new GradingInputs(
                new RepoRef("student/repo", SHA), new RepoRef("UTN-FRC/Tests", SHA), "tp1");

        assertThat(inputs.tests().repo()).isEqualTo("utn-frc/tests");
        assertThat(inputs.tests().sha()).isEqualTo(SHA);
    }

    @Test
    void keepsTheSourceRepositoryAsGiven() {
        final GradingInputs inputs = new GradingInputs(
                new RepoRef("Student/Repo", SHA), new RepoRef("utn-frc/tests", SHA), "tp1");

        assertThat(inputs.source().repo()).isEqualTo("Student/Repo");
    }
}
