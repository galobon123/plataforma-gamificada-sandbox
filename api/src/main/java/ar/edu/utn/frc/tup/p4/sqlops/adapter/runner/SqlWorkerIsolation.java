package ar.edu.utn.frc.tup.p4.sqlops.adapter.runner;

import java.util.Map;
import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/** A process with {@code app.sql.worker-enabled=true} only runs SQL work: by default it does not register in Eureka
 * (the Gateway would route public traffic to a process that reaches the Docker proxy), does not run the API's
 * background jobs and does not enable the Practical GitHub token flow, whose only consumer is the grading coordinator;
 * leaving it on would make the startup demand {@code app.client-secret} for a credential the worker never uses. The
 * defaults sit below real environment variables and command-line arguments, so an operator can still override each
 * one explicitly (for this flow, with {@code APP_GITHUB_PRACTICAL_ENABLED}); they sit above application.properties,
 * so the {@code PRACTICAL_GITHUB_TOKEN_ENABLED} placeholder of application-prod.properties no longer applies. */
public final class SqlWorkerIsolation implements EnvironmentPostProcessor, Ordered {
    /** The value every default takes. */
    private static final String OFF = "false";
    /** Name of the property source added in worker mode. */
    static final String SOURCE = "sqlWorkerIsolationDefaults";
    /** Property that turns this process into the SQL worker. */
    static final String WORKER_PROPERTY = "app.sql.worker-enabled";
    /** Settings that keep the worker out of the public API and away from the API's schedulers. */
    static final Map<String, Object> DEFAULTS = Map.of(
            "eureka.client.register-with-eureka", OFF,
            "app.outbox.relay.enabled", OFF,
            "app.grading.coordinator.enabled", OFF,
            "app.github.practical.enabled", OFF,
            "app.retention.enabled", OFF);

    /** Creates the post-processor. */
    @SuppressWarnings("PMD.UnnecessaryConstructor") // AtLeastOneConstructor asks for it
    public SqlWorkerIsolation() {
        // stateless
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        if (!Boolean.TRUE.equals(environment.getProperty(WORKER_PROPERTY, Boolean.class))
                || environment.getPropertySources().contains(SOURCE)) {
            return;
        }
        MapPropertySource defaults = new MapPropertySource(SOURCE, DEFAULTS);
        if (environment.getPropertySources().contains(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)) {
            environment.getPropertySources().addAfter(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, defaults);
        } else {
            environment.getPropertySources().addLast(defaults);
        }
    }

    /** Runs after the configuration files are loaded, so {@code app.sql.worker-enabled} can come from them.
     * @return the lowest precedence */
    @Override
    public int getOrder() {
        return LOWEST_PRECEDENCE;
    }
}
