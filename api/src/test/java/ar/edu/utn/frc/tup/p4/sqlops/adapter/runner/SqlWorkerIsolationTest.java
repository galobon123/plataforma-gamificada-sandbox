package ar.edu.utn.frc.tup.p4.sqlops.adapter.runner;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import static org.assertj.core.api.Assertions.assertThat;

class SqlWorkerIsolationTest {
    @Test
    void springBootDiscoversItThroughSpringFactories() {
        var found = org.springframework.core.io.support.SpringFactoriesLoader.loadFactoryNames(
                org.springframework.boot.EnvironmentPostProcessor.class, getClass().getClassLoader());

        assertThat(found).contains(SqlWorkerIsolation.class.getName());
    }

    private final SqlWorkerIsolation isolation = new SqlWorkerIsolation();

    private StandardEnvironment environment(Map<String, Object> fileProperties, Map<String, Object> systemEnvironment) {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new MapPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, systemEnvironment));
        env.getPropertySources().addLast(new MapPropertySource("applicationConfig", fileProperties));
        isolation.postProcessEnvironment(env, null);
        return env;
    }

    @Test
    void aWorkerDoesNotRegisterInEurekaNorRunTheApiBackgroundJobs() {
        StandardEnvironment env = environment(Map.of("app.sql.worker-enabled", "true",
                "eureka.client.register-with-eureka", "true", "app.outbox.relay.enabled", "true"), Map.of());

        assertThat(env.getProperty("eureka.client.register-with-eureka")).isEqualTo("false");
        assertThat(env.getProperty("app.outbox.relay.enabled")).isEqualTo("false");
        assertThat(env.getProperty("app.grading.coordinator.enabled")).isEqualTo("false");
        assertThat(env.getProperty("app.retention.enabled")).isEqualTo("false");
    }

    @Test
    void aWorkerDoesNotNeedThePracticalGitHubTokenFlowNorItsClientSecret() {
        StandardEnvironment env = environment(Map.of("app.sql.worker-enabled", "true",
                "app.github.practical.enabled", "true"), Map.of());

        assertThat(env.getProperty("app.github.practical.enabled")).isEqualTo("false");
    }

    @Test
    void anExplicitEnvironmentVariableCanTurnThePracticalFlowBackOnInAWorker() {
        StandardEnvironment env = environment(Map.of("app.sql.worker-enabled", "true"),
                Map.of("app.github.practical.enabled", "true"));

        assertThat(env.getProperty("app.github.practical.enabled")).isEqualTo("true");
    }

    @Test
    void anExplicitEnvironmentVariableStillOverridesTheWorkerDefault() {
        StandardEnvironment env = environment(Map.of("app.sql.worker-enabled", "true"),
                Map.of("app.outbox.relay.enabled", "true"));

        assertThat(env.getProperty("app.outbox.relay.enabled")).isEqualTo("true");
        assertThat(env.getProperty("eureka.client.register-with-eureka")).isEqualTo("false");
    }

    @Test
    void theApiProcessIsLeftUntouched() {
        StandardEnvironment env = environment(Map.of("app.sql.worker-enabled", "false",
                "eureka.client.register-with-eureka", "true"), Map.of());

        assertThat(env.getPropertySources().contains(SqlWorkerIsolation.SOURCE)).isFalse();
        assertThat(env.getProperty("eureka.client.register-with-eureka")).isEqualTo("true");
    }

    @Test
    void aMissingWorkerPropertyLeavesTheEnvironmentUntouched() {
        assertThat(environment(Map.of(), Map.of()).getPropertySources().contains(SqlWorkerIsolation.SOURCE)).isFalse();
    }
}
