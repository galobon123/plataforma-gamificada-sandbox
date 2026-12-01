package ar.edu.utn.frc.tup.p4.grading.usecase;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingConfigRejectedException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingIssue;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingParseException;
import ar.edu.utn.frc.tup.p4.grading.domain.config.GradingRule;
import ar.edu.utn.frc.tup.p4.grading.domain.config.InvalidGradingConfigurationException;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import ar.edu.utn.frc.tup.p4.shared.errors.ApiException;
import ar.edu.utn.frc.tup.p4.shared.errors.ErrorCode;
import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ValidateGradingConfigTest {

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

    private static final String YAML_WITH_IMAGE = """
            schemaVersion: 1
            profile: java21-junit
            image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 100
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

    private static final String YAML_INVALID_POINTS = """
            schemaVersion: 1
            profile: java21-junit
            suites:
              - id: basicos
                name: "Casos basicos"
                points: 0
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
            """;

    private final ValidateGradingConfig useCase = new ValidateGradingConfig(
            GradingProfileFixtures.parser(), GradingProfileFixtures.policy());

    @Nested
    @DisplayName("a configuration the dispatch would accept")
    class Accepted {

        @Test
        @DisplayName("without image gives no warnings")
        void validYamlWithoutImageGivesNoWarnings() {
            assertThat(useCase.validate(VALID_YAML)).isEmpty();
        }

        @Test
        @DisplayName("with image gives the deprecated-and-ignored warning")
        void yamlWithImageGivesTheDeprecatedWarning() {
            assertThat(useCase.validate(YAML_WITH_IMAGE))
                    .containsExactly(new ValidateGradingConfig.Warning("image", "DEPRECATED_IGNORED"));
        }

        @Test
        @DisplayName("of exactly 256 KiB in UTF-8 passes the size check")
        void exactly256KiBPassesTheSizeCheck() {
            final String yaml = padToBytes(VALID_YAML, ValidateGradingConfig.MAX_GRADING_CONFIG_BYTES);

            assertThat(yaml.getBytes(StandardCharsets.UTF_8)).hasSize(ValidateGradingConfig.MAX_GRADING_CONFIG_BYTES);
            assertThat(useCase.validate(yaml)).isEmpty();
        }
    }

    @Nested
    @DisplayName("a configuration the dispatch would reject")
    class Rejected {

        @Test
        @DisplayName("the parser's first violation comes back unchanged")
        void theParserRejectionPropagates() {
            assertThatThrownBy(() -> useCase.validate(YAML_INVALID_POINTS))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .extracting(ex -> ((GradingParseException) ex).getField())
                    .isEqualTo("points");
        }

        @Test
        @DisplayName("the rejection lists every issue the checker found (HU-8.3-T3)")
        void theRejectionListsEveryIssue() {
            assertThatThrownBy(() -> useCase.validate(YAML_INVALID_POINTS))
                    .isInstanceOfSatisfying(GradingConfigRejectedException.class, ex -> assertThat(ex.getIssues())
                            .containsExactly(new GradingIssue("suites[0].points", GradingRule.NON_POSITIVE,
                                    Map.of("min", 1))));
        }

        @Test
        @DisplayName("a rejection the checker cannot explain is one UNSPECIFIED issue and a WARN")
        void aRejectionTheCheckerCannotExplainIsUnspecified() {
            // The parser knows no profile, the checker's policy does: only the parser rejects.
            final ValidateGradingConfig drifting = new ValidateGradingConfig(
                    GradingProfileFixtures.parser(GradingProfileFixtures.policy(
                            GradingProfileFixtures.catalog(new GradingProfile[0]))),
                    GradingProfileFixtures.policy());
            final Logger logger = (Logger) LoggerFactory.getLogger(ValidateGradingConfig.class);
            final ListAppender<ILoggingEvent> appender = new ListAppender<>();
            appender.start();
            logger.addAppender(appender);
            try {
                assertThatThrownBy(() -> drifting.validate(VALID_YAML))
                        .isInstanceOfSatisfying(GradingConfigRejectedException.class, ex -> assertThat(ex.getIssues())
                                .containsExactly(new GradingIssue("profile", GradingRule.UNSPECIFIED, Map.of())));
                assertThat(appender.list).singleElement().satisfies(event -> {
                    assertThat(event.getLevel()).isEqualTo(Level.WARN);
                    assertThat(event.getFormattedMessage()).contains("checker drift").contains("profile");
                });
            } finally {
                logger.detachAppender(appender);
            }
        }

        @Test
        @DisplayName("a checker that fails still answers the rejection, as one UNSPECIFIED issue")
        void aFailingCheckerStillAnswersTheRejection() {
            // The validator reads the catalog once; the checker's read is the one that fails.
            final GradingProfileCatalog fixtures = GradingProfileFixtures.catalog();
            final GradingProfileCatalog failingSecondRead = new GradingProfileCatalog() {
                private int reads;

                @Override
                public Optional<GradingProfile> find(final String id) {
                    reads++;
                    if (reads > 1) {
                        throw new IllegalStateException("catalog down");
                    }
                    return fixtures.find(id);
                }

                @Override
                public List<GradingProfile> findAll() {
                    return fixtures.findAll();
                }

                @Override
                public List<GradingProfile> findActive() {
                    return fixtures.findActive();
                }
            };
            final ValidateGradingConfig failing = new ValidateGradingConfig(
                    GradingProfileFixtures.parser(), GradingProfileFixtures.policy(failingSecondRead));

            assertThatThrownBy(() -> failing.validate(YAML_INVALID_POINTS))
                    .isInstanceOfSatisfying(GradingConfigRejectedException.class, ex -> assertThat(ex.getIssues())
                            .containsExactly(new GradingIssue("suites[0].points", GradingRule.UNSPECIFIED, Map.of())));
        }

        @Test
        @DisplayName("the validator applies the policy it received")
        void theValidatorAppliesTheReceivedPolicy() {
            final ValidateGradingConfig withoutProfiles = new ValidateGradingConfig(
                    GradingProfileFixtures.parser(),
                    GradingProfileFixtures.policy(GradingProfileFixtures.catalog(new GradingProfile[0])));

            assertThatThrownBy(() -> withoutProfiles.validate(VALID_YAML))
                    .isInstanceOf(GradingParseException.class)
                    .extracting(ex -> ((GradingParseException) ex).getField())
                    .isEqualTo("profile");
        }

        @Test
        @DisplayName("more than 256 KiB in UTF-8 is rejected on grading_config, even under 262144 characters")
        void moreThan256KiBInBytesIsRejected() {
            final String yaml = padToBytes(VALID_YAML, ValidateGradingConfig.MAX_GRADING_CONFIG_BYTES + 2);

            assertThat(yaml.length()).isLessThanOrEqualTo(ValidateGradingConfig.MAX_GRADING_CONFIG_BYTES);
            assertThatThrownBy(() -> useCase.validate(yaml))
                    .isInstanceOfSatisfying(ApiException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(ex.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                        assertThat(ex.getParams()).containsEntry("field", "grading_config")
                                .containsEntry("max_bytes", 262144);
                    });
        }
    }

    @Nested
    @DisplayName("check, which hands back the validated configuration")
    class Check {

        @Test
        @DisplayName("returns the configuration with its profile for a valid draft")
        void returnsTheValidatedConfigWithItsProfile() {
            assertThat(useCase.check(VALID_YAML).getProfile()).isEqualTo("java21-junit");
        }

        @Test
        @DisplayName("throws the same exception validate throws for an invalid draft")
        void throwsTheSameExceptionAsValidate() {
            // The dry-run reads the exception type (HU-9.2-T3): check never runs the checker.
            assertThatThrownBy(() -> useCase.check(YAML_INVALID_POINTS))
                    .isExactlyInstanceOf(InvalidGradingConfigurationException.class)
                    .extracting(ex -> ((GradingParseException) ex).getField())
                    .isEqualTo("points");
        }

        @Test
        @DisplayName("keeps the size cap in bytes")
        void keepsTheSizeCap() {
            final String yaml = padToBytes(VALID_YAML, ValidateGradingConfig.MAX_GRADING_CONFIG_BYTES + 2);

            assertThatThrownBy(() -> useCase.check(yaml))
                    .isInstanceOfSatisfying(ApiException.class, ex -> {
                        assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                        assertThat(ex.getCode()).isEqualTo(ErrorCode.VALIDATION_ERROR);
                        assertThat(ex.getParams()).containsEntry("field", "grading_config")
                                .containsEntry("max_bytes", 262144);
                    });
        }
    }

    // Appends a YAML comment of two-byte characters (and one ASCII byte when the
    // gap is odd) until the UTF-8 encoding is exactly the requested size.
    private static String padToBytes(final String yaml, final int targetBytes) {
        final StringBuilder padded = new StringBuilder(yaml).append('#');
        int gap = targetBytes - padded.toString().getBytes(StandardCharsets.UTF_8).length;
        if (gap % 2 != 0) {
            padded.append('x');
            gap--;
        }
        padded.append("ñ".repeat(gap / 2));
        return padded.toString();
    }
}
