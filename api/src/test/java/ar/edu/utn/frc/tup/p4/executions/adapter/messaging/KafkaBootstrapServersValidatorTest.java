package ar.edu.utn.frc.tup.p4.executions.adapter.messaging;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaBootstrapServersValidatorTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(KafkaBootstrapServersValidator.class);

    @Test
    void startsWithABootstrapServer() {
        runner.withPropertyValues("spring.kafka.bootstrap-servers=kafka:9092")
                .run(context -> assertThat(context).hasNotFailed());
    }

    @Test
    void failsWhenTheValueIsMissing() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    @Test
    void failsWhenTheValueIsBlankAndNamesTheVariable() {
        runner.withPropertyValues("spring.kafka.bootstrap-servers=")
                .run(context -> assertThat(context.getStartupFailure())
                        .hasRootCauseInstanceOf(IllegalStateException.class)
                        .rootCause().hasMessageContaining("SPRING_KAFKA_BOOTSTRAP_SERVERS"));
    }

    @Test
    void failsWhenThePlaceholderStayedLiteral() {
        runner.withPropertyValues("spring.kafka.bootstrap-servers=${SPRING_KAFKA_BOOTSTRAP_SERVERS}")
                .run(context -> assertThat(context).hasFailed());
    }
}
