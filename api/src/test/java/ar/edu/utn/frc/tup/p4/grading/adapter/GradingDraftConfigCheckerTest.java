package ar.edu.utn.frc.tup.p4.grading.adapter;

import ar.edu.utn.frc.tup.p4.executions.domain.DraftConfigCheck;
import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigParser;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException;
import ar.edu.utn.frc.tup.p4.grading.usecase.ValidateGradingConfig;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link GradingDraftConfigChecker} (HU-9.2-T3).
 */
class GradingDraftConfigCheckerTest {

    private static final String VALID_YAML = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

    private static final String YAML_INVALID_POINTS = VALID_YAML.replace("points: 100", "points: 0");

    private final GradingDraftConfigChecker checker = new GradingDraftConfigChecker(
            new ValidateGradingConfig(GradingProfileFixtures.parser(), GradingProfileFixtures.policy()));

    @Test
    void aValidDraftCarriesItsProfile() {
        final DraftConfigCheck check = checker.check(VALID_YAML);

        assertThat(check.valid()).isTrue();
        assertThat(check.profile()).isEqualTo("java21-junit");
    }

    @Test
    void anInvalidDraftCarriesTheFieldAndTheMessageOfTheException() {
        final DraftConfigCheck check = checker.check(YAML_INVALID_POINTS);

        assertThat(check.valid()).isFalse();
        assertThat(check.profile()).isNull();
        assertThat(check.field()).isEqualTo("points");
        assertThat(check.message()).contains("points");
    }

    @Test
    void anUnknownProfileIsReportedOnTheProfileField() {
        final DraftConfigCheck check = checker.check(VALID_YAML.replace("java21-junit", "cobol-85"));

        assertThat(check.valid()).isFalse();
        assertThat(check.field()).isEqualTo("profile");
        assertThat(check.unsupportedProfile()).isTrue();
    }

    @Test
    void aMissingProfileKeyIsInvalidNotUnsupported() {
        final DraftConfigCheck check = checker.check(VALID_YAML.replace("profile: java21-junit\n", ""));

        assertThat(check.valid()).isFalse();
        assertThat(check.unsupportedProfile()).isFalse();
    }

    @Test
    void anOrdinaryRejectionIsNotAnUnsupportedProfile() {
        assertThat(checker.check(YAML_INVALID_POINTS).unsupportedProfile()).isFalse();
    }

    @Test
    void anExceptionThatIsNotAParseErrorPropagates() {
        final GradingConfigParser broken = mock(GradingConfigParser.class);
        when(broken.validateAndParse(VALID_YAML)).thenThrow(new IllegalStateException("catalog down"));
        final GradingDraftConfigChecker failing = new GradingDraftConfigChecker(
                new ValidateGradingConfig(broken, GradingProfileFixtures.policy()));

        assertThatThrownBy(() -> failing.check(VALID_YAML))
                .isInstanceOf(IllegalStateException.class)
                .isNotInstanceOf(GradingParseException.class);
    }
}
