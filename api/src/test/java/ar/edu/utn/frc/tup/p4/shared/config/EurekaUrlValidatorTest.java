package ar.edu.utn.frc.tup.p4.shared.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class EurekaUrlValidatorTest {

    private static final String ENABLED = "eureka.client.enabled=true";
    private static final String ZONE = "eureka.client.service-url.defaultZone";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EurekaUrlValidator.class);

    @Test
    void startsWithAnUrl() {
        runner.withPropertyValues(ENABLED, ZONE + "=http://eureka:8761/eureka/")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void doesNothingWhenEurekaIsDisabled() {
        runner.withPropertyValues("eureka.client.enabled=false", ZONE + "=")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void failsWhenEnabledWithoutAnUrl() {
        runner.withPropertyValues(ENABLED)
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void failsWhenTheFlagIsMissingAndThereIsNoUrl() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    @Test
    void failsWhenTheUrlIsBlankAndNamesTheVariable() {
        runner.withPropertyValues(ENABLED, ZONE + "=")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .rootCause().hasMessageContaining("EUREKA_URL"));
    }

    @Test
    void failsWhenThePlaceholderStayedLiteral() {
        runner.withPropertyValues(ENABLED, ZONE + "=${EUREKA_URL}")
                .run(context -> assertThat(context).hasFailed());
    }
}
