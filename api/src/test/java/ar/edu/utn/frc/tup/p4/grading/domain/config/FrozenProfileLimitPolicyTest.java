package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** HU-12.3-T2: the policy built from a frozen snapshot, with no catalog behind it. */
class FrozenProfileLimitPolicyTest {

    private static final ToolSnapshot SNAPSHOT = new ToolSnapshot(GradingProfileFixtures.TEST_IMAGE, "1.2.2",
            new BigDecimal("2.00"), 512, 60, 512, 90, 768);

    private static final String YAML_TEMPLATE = """
            schemaVersion: 1
            profile: java21-junit
            limits: { timeoutSec: %d, memoryMb: %d }
            suites:
              - id: basicos
                name: "Basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

    private final GradingProfileLimitPolicy policy = GradingProfileLimitPolicy.frozen("java21-junit", SNAPSHOT);

    @Test
    void exposesTheFrozenMaximaOfItsOwnProfile() {
        assertThat(policy.isSupported("java21-junit")).isTrue();
        assertThat(policy.getMaxTimeoutSec("java21-junit")).isEqualTo(90);
        assertThat(policy.getMaxMemoryMb("java21-junit")).isEqualTo(768);
        assertThat(policy.getSupportedProfiles()).containsExactly("java21-junit");
    }

    @Test
    void anyOtherProfileIsUnsupported() {
        assertThat(policy.isSupported("other")).isFalse();
        assertThatThrownBy(() -> policy.validateProfile("other"))
                .isInstanceOf(UnsupportedProfileException.class);
        assertThatThrownBy(() -> policy.getMaxTimeoutSec("  "))
                .isInstanceOf(InvalidGradingConfigurationException.class);
    }

    @Test
    void aDifferentProfileIsReportedAsAMismatchWithTheAcceptedOne() {
        assertThatThrownBy(() -> policy.validateProfile("java21-spring"))
                .isInstanceOf(UnsupportedProfileException.class)
                .hasMessage("grading.yml declares profile 'java21-spring' but the job was accepted with profile"
                        + " 'java21-junit'");
    }

    @Test
    void theAcceptedProfileItselfPassesValidation() {
        policy.validateProfile("java21-junit");
        assertThat(policy.resolveLimits(" java21-junit ").maxTimeoutSec()).isEqualTo(90);
    }

    @Test
    void aYmlWithinTheFrozenMaximaIsAccepted() {
        final GradingConfig config = GradingProfileFixtures.parser()
                .validateAndParse(YAML_TEMPLATE.formatted(90, 768), policy);

        assertThat(config.getLimits().getTimeoutSec()).isEqualTo(90);
    }

    @Test
    void aYmlAboveTheFrozenTimeoutIsRejected() {
        assertThatThrownBy(() -> GradingProfileFixtures.parser()
                .validateAndParse(YAML_TEMPLATE.formatted(91, 512), policy))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("(91s) exceeds the profile maximum 'java21-junit' (90s)");
    }

    @Test
    void aSnapshotThatRecordedJavaRejectsVitestSelectors() {
        final ToolSnapshot java = new ToolSnapshot(GradingProfileFixtures.TEST_IMAGE, "1.2.2",
                new BigDecimal("2.00"), 512, 60, 512, 90, 768, "JAVA");
        final String yaml = YAML_TEMPLATE.formatted(60, 512).replace("ej4.BasicTest", "tests/math.spec.mjs");

        assertThatThrownBy(() -> GradingProfileFixtures.parser()
                .validateAndParse(yaml, GradingProfileLimitPolicy.frozen("java21-junit", java)))
                .isInstanceOf(InvalidGradingConfigurationException.class);
    }

    @Test
    void aSnapshotWithoutARecordedSyntaxStillAcceptsEither() {
        final String yaml = YAML_TEMPLATE.formatted(60, 512).replace("ej4.BasicTest", "tests/math.spec.mjs");

        assertThat(GradingProfileFixtures.parser().validateAndParse(yaml, policy).getSuites()).hasSize(1);
    }

    @Test
    void aYmlAboveTheFrozenMemoryIsRejected() {
        assertThatThrownBy(() -> GradingProfileFixtures.parser()
                .validateAndParse(YAML_TEMPLATE.formatted(60, 769), policy))
                .isInstanceOf(InvalidGradingConfigurationException.class)
                .hasMessageContaining("(769MB) exceeds the profile maximum 'java21-junit' (768MB)");
    }
}
