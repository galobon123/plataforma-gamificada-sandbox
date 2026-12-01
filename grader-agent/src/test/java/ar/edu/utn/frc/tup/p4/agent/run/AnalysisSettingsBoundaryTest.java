package ar.edu.utn.frc.tup.p4.agent.run;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("AnalysisSettings boundary tests")
class AnalysisSettingsBoundaryTest {

    private static final RunnerLimits VALID_LIMITS =
            new RunnerLimits(1.0, 512, 100, 30);

    @ParameterizedTest
    @ValueSource(ints = {0, 1001})
    void maxMethodsOutsideRangeIsRejected(int methods) {
        assertThatThrownBy(() -> new AnalysisSettings("img", VALID_LIMITS, methods, 500, "hint"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxMethods out of range");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 1000})
    void maxMethodsAtTheEdgesIsAccepted(int methods) {
        AnalysisSettings settings = new AnalysisSettings("img", VALID_LIMITS, methods, 500, "hint");
        assertThat(settings.maxMethods()).isEqualTo(methods);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 100_001})
    void maxClassLinesOutsideRangeIsRejected(int lines) {
        assertThatThrownBy(() -> new AnalysisSettings("img", VALID_LIMITS, 20, lines, "hint"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("maxClassLines out of range");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 100_000})
    void maxClassLinesAtTheEdgesIsAccepted(int lines) {
        AnalysisSettings settings = new AnalysisSettings("img", VALID_LIMITS, 20, lines, "hint");
        assertThat(settings.maxClassLines()).isEqualTo(lines);
    }
}
