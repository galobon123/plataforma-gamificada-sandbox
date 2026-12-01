package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ToolSnapshot;
import ar.edu.utn.frc.tup.p4.grading.usecase.ValidateGradingConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The profile minimum is enforced where the professor saves a {@code grading.yml}; a config already stored
 * below it keeps being graded.
 */
@DisplayName("Profile minimum limits of a grading.yml")
class GradingLimitsMinimumTest {

    private static final String TEMPLATE = """
            schemaVersion: 1
            profile: java21-spring
            limits:
              timeoutSec: %s
              memoryMb: %s
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

    private static final GradingProfile SPRING = GradingProfileFixtures.JAVA_SPRING_WITH_MINIMUMS;

    private final GradingProfileLimitPolicy policy =
            GradingProfileFixtures.policy(GradingProfileFixtures.catalog(SPRING));
    private final GradingYamlParser parser = new GradingYamlParser(policy);
    private final ValidateGradingConfig validate = new ValidateGradingConfig(parser, policy);

    private static String yaml(final Object timeout, final Object memory) {
        return TEMPLATE.formatted(timeout, memory);
    }

    @Test
    @DisplayName("the policy resolves the minimums of the profile")
    void policyResolvesTheMinimums() {
        final ProfileLimits limits = policy.resolveLimits("java21-spring");

        assertThat(limits.minTimeoutSec()).isEqualTo(40);
        assertThat(limits.minMemoryMb()).isEqualTo(320);
    }

    @Test
    @DisplayName("a timeout below the profile minimum is rejected when the professor saves the config")
    void timeoutBelowTheMinimumIsRejectedOnSave() {
        assertThatThrownBy(() -> validate.validate(yaml(39, 512)))
                .isInstanceOfSatisfying(GradingConfigRejectedException.class, ex -> {
                    assertThat(ex.getIssues()).containsExactly(new GradingIssue("limits.timeoutSec",
                            GradingRule.LIMIT_BELOW_MINIMUM, Map.of("min", 40)));
                    assertThat(ex.getField()).isEqualTo("limits.timeoutSec");
                    assertThat(ex.getCause().getMessage()).isEqualTo("limit below minimum: field "
                            + "'limits.timeoutSec' (39s) is below the profile minimum 'java21-spring' (40s)");
                });
    }

    @Test
    @DisplayName("a memory below the profile minimum is rejected when the professor saves the config")
    void memoryBelowTheMinimumIsRejectedOnSave() {
        assertThatThrownBy(() -> validate.validate(yaml(60, 256)))
                .isInstanceOfSatisfying(GradingConfigRejectedException.class, ex -> {
                    assertThat(ex.getIssues()).containsExactly(new GradingIssue("limits.memoryMb",
                            GradingRule.LIMIT_BELOW_MINIMUM, Map.of("min", 320)));
                    assertThat(ex.getField()).isEqualTo("limits.memoryMb");
                    assertThat(ex.getCause().getMessage()).isEqualTo("limit below minimum: field "
                            + "'limits.memoryMb' (256MB) is below the profile minimum 'java21-spring' (320MB)");
                });
    }

    @Test
    @DisplayName("the checker lists the two limits below the minimum")
    void checkerListsBothLimitsBelowTheMinimum() {
        assertThat(GradingConfigChecker.check(yaml(10, 256), policy).issues()).containsExactly(
                new GradingIssue("limits.timeoutSec", GradingRule.LIMIT_BELOW_MINIMUM, Map.of("min", 40)),
                new GradingIssue("limits.memoryMb", GradingRule.LIMIT_BELOW_MINIMUM, Map.of("min", 320)));
    }

    @Test
    @DisplayName("limits exactly at the minimum are accepted")
    void limitsAtTheMinimumAreAccepted() {
        assertThat(validate.validate(yaml(40, 320))).isEmpty();
        assertThat(GradingConfigChecker.check(yaml(40, 320), policy).issues()).isEmpty();
    }

    @Test
    @DisplayName("a config stored below the minimum is still parsed when a job is graded")
    void storedConfigBelowTheMinimumStillParsesAtGradingTime() {
        final GradingConfig live = parser.validateAndParse(yaml(10, 256));
        assertThat(live.getLimits().getTimeoutSec()).isEqualTo(10);
        assertThat(live.getLimits().getMemoryMb()).isEqualTo(256);

        final ToolSnapshot frozen = new ToolSnapshot(GradingProfileFixtures.TEST_IMAGE, "1.0.0",
                new BigDecimal("2.00"), 512, 60, 1024, 60, 1024);
        final GradingConfig fromSnapshot = parser.validateAndParse(yaml(10, 256),
                GradingProfileLimitPolicy.frozen("java21-spring", frozen));
        assertThat(fromSnapshot.getLimits().getTimeoutSec()).isEqualTo(10);
        assertThat(fromSnapshot.getLimits().getMemoryMb()).isEqualTo(256);
    }

    @Test
    @DisplayName("zero and above-maximum limits keep their existing rules")
    void existingPositiveAndMaximumRulesStillHold() {
        assertThatThrownBy(() -> validate.validate(yaml(0, 512)))
                .isInstanceOfSatisfying(GradingConfigRejectedException.class, ex ->
                        assertThat(ex.getIssues()).containsExactly(new GradingIssue("limits.timeoutSec",
                                GradingRule.NON_POSITIVE, Map.of("min", 1))));
        assertThatThrownBy(() -> validate.validate(yaml(61, 512)))
                .isInstanceOfSatisfying(GradingConfigRejectedException.class, ex ->
                        assertThat(ex.getIssues()).containsExactly(new GradingIssue("limits.timeoutSec",
                                GradingRule.LIMIT_EXCEEDED, Map.of("max", 60))));
        assertThatThrownBy(() -> validate.validate(yaml(60, 1025)))
                .isInstanceOfSatisfying(GradingConfigRejectedException.class, ex ->
                        assertThat(ex.getIssues()).containsExactly(new GradingIssue("limits.memoryMb",
                                GradingRule.LIMIT_EXCEEDED, Map.of("max", 1024))));
    }
}
