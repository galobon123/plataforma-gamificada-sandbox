package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingInputs;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class GradingInputsTestBuilderTest {

    @Test
    @DisplayName("Default builder produces owner/name repos with 40-char SHAs and a tests path")
    void defaultBuilderProducesValidInputs() {
        GradingInputs inputs = TestBuilders.aGradingInputs().build();

        assertThat(inputs.source().repo()).isEqualTo("student/exercise-repo");
        assertThat(inputs.source().sha()).matches("^[0-9a-f]{40}$");
        assertThat(inputs.tests().repo()).isEqualTo("faculty/exercise-tests");
        assertThat(inputs.tests().sha()).matches("^[0-9a-f]{40}$");
        assertThat(inputs.testsPath()).isEqualTo("exercises/tp1");
    }

    @Test
    @DisplayName("Custom attributes are properly mapped")
    void customAttributesAreMapped() {
        String sourceSha = "0123456789abcdef0123456789abcdef01234567";
        String testsSha = "fedcba9876543210fedcba9876543210fedcba98";

        GradingInputs inputs = TestBuilders.aGradingInputs()
                .withSourceRepo("org/source")
                .withSourceSha(sourceSha)
                .withTestsRepo("org/tests")
                .withTestsSha(testsSha)
                .withTestsPath("suites/tp2")
                .build();

        assertThat(inputs.source().repo()).isEqualTo("org/source");
        assertThat(inputs.source().sha()).isEqualTo(sourceSha);
        assertThat(inputs.tests().repo()).isEqualTo("org/tests");
        assertThat(inputs.tests().sha()).isEqualTo(testsSha);
        assertThat(inputs.testsPath()).isEqualTo("suites/tp2");
    }
}
