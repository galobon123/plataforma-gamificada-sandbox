package ar.edu.utn.frc.tup.p4.grading.adapter;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The composition flags are read with {@code @Value("${sandbox.composition...}")} (see
 * {@link GradingClaimConfiguration}, {@link PendingJobStepConfiguration} and
 * {@link GradingManifestConfiguration}). This pins that the environment variables the deployment forwards
 * ({@code .tpi/platform/docker-compose.yml}) reach those exact expressions through relaxed binding, so a
 * renamed property or variable cannot silently leave a flag at its default.
 */
class CompositionFlagsEnvironmentBindingTest {

    /** The flags as the configuration classes resolve them, with the same expressions and defaults. */
    record Flags(boolean enabled, boolean perComponentEnabled, int maxGradedComponents) {
    }

    @Configuration(proxyBeanMethods = false)
    static class FlagsConfig {

        @Bean
        Flags flags(@Value("${sandbox.composition.enabled:false}") final boolean enabled,
                    @Value("${sandbox.composition.per-component.enabled:false}") final boolean perComponent,
                    @Value("${sandbox.composition.max-graded-components:4}") final int maxGraded) {
            return new Flags(enabled, perComponent, maxGraded);
        }
    }

    private static ApplicationContextRunner runnerWithEnvironment(final Map<String, Object> environment) {
        return new ApplicationContextRunner()
                .withUserConfiguration(FlagsConfig.class)
                .withInitializer(context -> {
                    final StandardEnvironment env = (StandardEnvironment) context.getEnvironment();
                    env.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                            new SystemEnvironmentPropertySource(
                                    StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, environment));
                    ConfigurationPropertySources.attach(env);
                });
    }

    @Test
    void theFlagsBindFromTheEnvironmentVariablesTheDeploymentForwards() {
        runnerWithEnvironment(Map.of(
                "SANDBOX_COMPOSITION_ENABLED", "true",
                "SANDBOX_COMPOSITION_PER_COMPONENT_ENABLED", "true",
                "SANDBOX_COMPOSITION_MAX_GRADED_COMPONENTS", "3"))
                .run(context -> assertThat(context.getBean(Flags.class))
                        .isEqualTo(new Flags(true, true, 3)));
    }

    @Test
    void eachFlagBindsOnItsOwn() {
        runnerWithEnvironment(Map.of("SANDBOX_COMPOSITION_PER_COMPONENT_ENABLED", "true"))
                .run(context -> assertThat(context.getBean(Flags.class)).isEqualTo(new Flags(false, true, 4)));
        runnerWithEnvironment(Map.of("SANDBOX_COMPOSITION_MAX_GRADED_COMPONENTS", "2"))
                .run(context -> assertThat(context.getBean(Flags.class)).isEqualTo(new Flags(false, false, 2)));
    }

    @Test
    void withoutTheVariablesTheCodeDefaultsApply() {
        runnerWithEnvironment(Map.of())
                .run(context -> assertThat(context.getBean(Flags.class)).isEqualTo(new Flags(false, false, 4)));
    }
}
