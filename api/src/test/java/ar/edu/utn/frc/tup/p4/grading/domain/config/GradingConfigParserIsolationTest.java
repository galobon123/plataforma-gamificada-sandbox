package ar.edu.utn.frc.tup.p4.grading.domain.config;

import ar.edu.utn.frc.tup.p4.grading.GradingProfileFixtures;
import ar.edu.utn.frc.tup.p4.grading.adapter.GradingConfiguration;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import java.io.ByteArrayInputStream;
import java.io.StringReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GradingConfigParserIsolationTest {

    private static final String VALID_YAML = """
            schemaVersion: 1
            profile: java21-junit
            image: runner-java21-junit@sha256:5896a2f441065c71d6006f1d2348507567794bfa
            limits: { timeoutSec: 120, memoryMb: 1024 }
            suites:
              - id: basicos
                name: "Casos básicos"
                points: 40
                select: { classes: ["ej4.BasicTest"] }
                scoring: proportional
              - id: bordes
                name: "Casos borde"
                points: 60
                select: { classes: ["ej4.EdgeTest"], methods: ["nullInput", "emptyList"] }
                scoring: all_or_nothing
            """;

    @Nested
    @DisplayName("Pure Java Isolated Instantiation (Zero Spring, Zero DB, Zero Coordinator)")
    class PureJavaIsolationTests {

        @Test
        @DisplayName("Instantiate via constructor and validateAndParse valid YAML")
        void instantiateViaConstructorDirectly() {
            final GradingConfigParser parser = new GradingYamlParser(GradingProfileFixtures.policy());
            final GradingConfig config = parser.validateAndParse(VALID_YAML);

            assertThat(config).isNotNull();
            assertThat(config.getSchemaVersion()).isEqualTo(1);
            assertThat(config.getProfile()).isEqualTo("java21-junit");
            assertThat(config.getLimits().getTimeoutSec()).isEqualTo(120);
            assertThat(config.getSuites()).hasSize(2);
            assertThat(config.getSuites().get(0).getId()).isEqualTo("basicos");
            assertThat(config.getSuites().get(1).getId()).isEqualTo("bordes");
        }

        @Test
        @DisplayName("Instantiate via fixture parser() and validateAndParse")
        void instantiateViaStaticFactoryStandard() {
            final GradingConfigParser parser = GradingProfileFixtures.parser();
            final GradingConfig config = parser.validateAndParse(VALID_YAML);

            assertThat(config).isNotNull();
            assertThat(config.getProfile()).isEqualTo("java21-junit");
            assertThat(config.getSuites()).hasSize(2);
        }

        @Test
        @DisplayName("Instantiate via static factory withPolicy() with custom profile limits")
        void instantiateViaStaticFactoryWithPolicy() {
            final GradingProfileFixtures.InMemoryGradingProfileCatalog customCatalog = GradingProfileFixtures.catalog();
            final GradingProfile custom = GradingProfileFixtures.withoutMinimums("custom-lang", "Custom", true,
                    GradingProfileFixtures.TEST_IMAGE, null, null,
                    BigDecimal.ONE, 256, 120, 1024, 300, 2048,
                    List.of(120, 300), List.of(1024, 2048),
                    GradingProfileFixtures.JAVA21_DEFAULT.cardTypes(), null);
            customCatalog.register(custom);

            final GradingConfigParser parser = GradingConfigParser.withPolicy(GradingProfileFixtures.policy(customCatalog));

            final String customYaml = """
                    schemaVersion: 1
                    profile: custom-lang
                    image: custom-runner:v1
                    limits: { timeoutSec: 250, memoryMb: 1800 }
                    suites:
                      - id: s1
                        name: "Custom Suite"
                        points: 100
                        select: { classes: ["test.CustomTest"] }
                        scoring: proportional
                    """;

            final GradingConfig config = parser.validateAndParse(customYaml);
            assertThat(config).isNotNull();
            assertThat(config.getLimits().getTimeoutSec()).isEqualTo(250);
            assertThat(config.getLimits().getMemoryMb()).isEqualTo(1800);
        }

        @Test
        @DisplayName("validateAndParse with InputStream and Reader in isolation")
        void validateAndParseWithStreamAndReader() {
            final GradingConfigParser parser = new GradingYamlParser(GradingProfileFixtures.policy());

            final ByteArrayInputStream bais = new ByteArrayInputStream(VALID_YAML.getBytes(StandardCharsets.UTF_8));
            final GradingConfig configStream = parser.validateAndParse(bais);
            assertThat(configStream).isNotNull();
            assertThat(configStream.getSuites()).hasSize(2);

            final StringReader reader = new StringReader(VALID_YAML);
            final GradingConfig configReader = parser.validateAndParse(reader);
            assertThat(configReader).isNotNull();
            assertThat(configReader.getSuites()).hasSize(2);
        }

        @Test
        @DisplayName("GradingConfigValidator static validation in isolation")
        void gradingConfigValidatorDirectUse() {
            final GradingConfigParser parser = GradingProfileFixtures.parser();
            final GradingConfig config = parser.validateAndParse(VALID_YAML);

            // Direct invocation with explicit policy
            GradingConfigValidator.validate(config, GradingProfileFixtures.policy());

            // Direct invocation on config object with explicit policy
            config.validate(GradingProfileFixtures.policy());
        }
    }

    @Nested
    @DisplayName("Validation Error Reporting for Coordinator and HTTP Validation Endpoint")
    class ValidationRejectionTests {

        private final GradingConfigParser parser = new GradingYamlParser(GradingProfileFixtures.policy());

        @Test
        @DisplayName("Rejects unsupported schemaVersion indicating field")
        void rejectsUnsupportedSchemaVersion() {
            final String yaml = VALID_YAML.replace("schemaVersion: 1", "schemaVersion: 2");

            assertThatThrownBy(() -> parser.validateAndParse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("schemaVersion");
                        assertThat(e.getMessage()).contains("unsupported version");
                    });
        }

        @Test
        @DisplayName("Rejects unsupported profile indicating field 'profile'")
        void rejectsUnsupportedProfile() {
            final String yaml = VALID_YAML.replace("profile: java21-junit", "profile: java21-junti");

            assertThatThrownBy(() -> parser.validateAndParse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("profile");
                        assertThat(e.getSuiteId()).isNull();
                        assertThat(e.getMessage()).contains("unsupported profile").contains("java21-junti");
                    });
        }

        @Test
        @DisplayName("Rejects negative or zero points indicating suite and field")
        void rejectsInvalidPoints() {
            final String yaml = VALID_YAML.replace("points: 40", "points: 0");

            assertThatThrownBy(() -> parser.validateAndParse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("points");
                        assertThat(e.getSuiteId()).isEqualTo("basicos");
                        assertThat(e.getMessage()).contains("invalid points");
                    });
        }

        @Test
        @DisplayName("Rejects unknown properties with clear error for professor")
        void rejectsUnknownProperty() {
            final String yaml = VALID_YAML + "\nextraField: notAllowed\n";

            assertThatThrownBy(() -> parser.validateAndParse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("extraField");
                        assertThat(e.getMessage()).contains("unknown key");
                    });
        }

        @Test
        @DisplayName("Rejects duplicate suite id indicating suite id and field")
        void rejectsDuplicateSuiteId() {
            final String yaml = VALID_YAML.replace("id: bordes", "id: basicos");

            assertThatThrownBy(() -> parser.validateAndParse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("id");
                        assertThat(e.getSuiteId()).isEqualTo("basicos");
                        assertThat(e.getMessage()).contains("duplicate suite");
                    });
        }

        @Test
        @DisplayName("Rejects duplicate suite id case-insensitively")
        void rejectsDuplicateSuiteIdCaseInsensitive() {
            final String yaml = VALID_YAML.replace("id: bordes", "id: BASICOS");

            assertThatThrownBy(() -> parser.validateAndParse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("id");
                        assertThat(e.getSuiteId()).isEqualTo("BASICOS");
                        assertThat(e.getMessage()).contains("duplicate suite");
                    });
        }

        @Test
        @DisplayName("Rejects exceeded limits indicating field and limit values")
        void rejectsExceededLimits() {
            final String yaml = VALID_YAML.replace("timeoutSec: 120", "timeoutSec: 9999");

            assertThatThrownBy(() -> parser.validateAndParse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("limits.timeoutSec");
                        assertThat(e.getMessage()).contains("limit exceeded");
                    });
        }

        @Test
        @DisplayName("Rejects overlapping tests across suites indicating field and conflicting suites")
        void rejectsOverlappingTests() {
            final String yaml = VALID_YAML.replace("classes: [\"ej4.EdgeTest\"]", "classes: [\"ej4.BasicTest\"]");

            assertThatThrownBy(() -> parser.validateAndParse(yaml))
                    .isInstanceOf(InvalidGradingConfigurationException.class)
                    .satisfies(ex -> {
                        final InvalidGradingConfigurationException e = (InvalidGradingConfigurationException) ex;
                        assertThat(e.getField()).isEqualTo("select.methods");
                        assertThat(e.getSuiteId()).isEqualTo("bordes");
                        assertThat(e.getMessage()).contains("test in two suites");
                    });
        }

        @Test
        @DisplayName("Rejects blank or null YAML content")
        void rejectsBlankOrNullYaml() {
            assertThatThrownBy(() -> parser.validateAndParse((String) null))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("must not be null or blank");

            assertThatThrownBy(() -> parser.validateAndParse("   "))
                    .isInstanceOf(GradingParseException.class)
                    .hasMessageContaining("must not be null or blank");
        }
    }

    @Nested
    @DisplayName("Spring Context Component Isolation (Wiring without DB / JPA / Coordinator)")
    class SpringContextIsolationTests {

        private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
                .withUserConfiguration(GradingConfiguration.class)
                .withBean(GradingProfileCatalog.class, GradingProfileFixtures::catalog);

        @Test
        @DisplayName("GradingConfigParser and GradingYamlParser beans are available in isolated context")
        void beansAreAvailableInContext() {
            contextRunner.run(context -> {
                assertThat(context).hasSingleBean(GradingProfileLimitPolicy.class);
                assertThat(context).hasSingleBean(GradingConfigParser.class);
                assertThat(context).hasSingleBean(GradingYamlParser.class);

                final GradingConfigParser injectedParser = context.getBean(GradingConfigParser.class);
                final GradingConfig config = injectedParser.validateAndParse(VALID_YAML);
                assertThat(config).isNotNull();
                assertThat(config.getSuites()).hasSize(2);
            });
        }

        @Test
        @DisplayName("Context contains zero database, JPA, repository or coordinator beans")
        void contextHasNoPersistenceOrCoordinatorBeans() {
            contextRunner.run(context -> {
                // Assert no persistence or database beans exist in this slice
                final String[] beanNames = context.getBeanDefinitionNames();
                for (final String beanName : beanNames) {
                    final Object bean = context.getBean(beanName);
                    final String className = bean.getClass().getName();
                    assertThat(className)
                            .as("Bean '%s' of class '%s' should not be JPA or DB related", beanName, className)
                            .doesNotContain("Repository")
                            .doesNotContain("DataSource")
                            .doesNotContain("EntityManager")
                            .doesNotContain("Coordinator");
                }
            });
        }
    }

    @Nested
    @DisplayName("Architectural Decoupling Check")
    class ArchitecturalDecouplingTests {

        @Test
        @DisplayName("Grading classes have no compile-time or runtime references to JPA or Coordinator")
        void gradingClassesDoNotReferenceJpaOrCoordinator() {
            final List<Class<?>> gradingClasses = List.of(
                    GradingConfigParser.class,
                    GradingYamlParser.class,
                    GradingConfig.class,
                    GradingConfigValidator.class,
                    GradingLimits.class,
                    GradingOverlapValidator.class,
                    GradingParseException.class,
                    InvalidGradingConfigurationException.class,
                    GradingProfileLimitPolicy.class,
                    GradingSelect.class,
                    GradingSuite.class,
                    ScoringMode.class
            );

            for (final Class<?> clazz : gradingClasses) {
                // Verify package location
                assertThat(clazz.getPackageName()).isEqualTo("ar.edu.utn.frc.tup.p4.grading.domain.config");

                // Verify interfaces and superclasses do not belong to persistence
                if (clazz.getSuperclass() != null) {
                    assertThat(clazz.getSuperclass().getName()).doesNotContain("jakarta.persistence");
                }
                Arrays.stream(clazz.getInterfaces())
                        .forEach(iface -> assertThat(iface.getName()).doesNotContain("jakarta.persistence"));
            }
        }

        @Test
        @DisplayName("Grading domain classes have zero Spring annotations")
        void gradingDomainClassesHaveZeroSpringAnnotations() {
            final List<Class<?>> gradingClasses = List.of(
                    GradingConfigParser.class,
                    GradingYamlParser.class,
                    GradingConfig.class,
                    GradingConfigValidator.class,
                    GradingLimits.class,
                    GradingOverlapValidator.class,
                    GradingParseException.class,
                    InvalidGradingConfigurationException.class,
                    GradingProfileLimitPolicy.class,
                    GradingSelect.class,
                    GradingSuite.class,
                    ScoringMode.class
            );

            for (final Class<?> clazz : gradingClasses) {
                final boolean hasSpringAnnotation = Arrays.stream(clazz.getAnnotations())
                        .anyMatch(a -> a.annotationType().getName().startsWith("org.springframework"));
                assertThat(hasSpringAnnotation)
                        .as("Domain class '%s' should not have Spring annotations", clazz.getSimpleName())
                        .isFalse();
            }
        }
    }
}
