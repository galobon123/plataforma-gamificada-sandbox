package ar.edu.utn.frc.tup.p4.executions.adapter.messaging;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.ProducerFactory;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class KafkaPropertiesSpringResolutionTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class));

    @Test
    @SuppressWarnings("unchecked")
    void resolvesSaslPropertiesThroughSpringBootKafkaAutoConfiguration() {
        this.contextRunner.withPropertyValues(
                "spring.kafka.producer.properties.sasl.mechanism=PLAIN",
                "spring.kafka.producer.properties.sasl.jaas.config=org.apache.kafka.common.security.plain.PlainLoginModule required username=\"test\" password=\"test\";"
        ).run((context) -> {
            ProducerFactory<?, ?> factory = context.getBean(ProducerFactory.class);
            assertThat(factory).isInstanceOf(DefaultKafkaProducerFactory.class);

            Map<String, Object> props = ((DefaultKafkaProducerFactory<?, ?>) factory).getConfigurationProperties();

            assertThat(props)
                    .containsEntry("sasl.mechanism", "PLAIN")
                    .containsEntry("sasl.jaas.config", "org.apache.kafka.common.security.plain.PlainLoginModule required username=\"test\" password=\"test\";");
        });
    }

    @Test
    @SuppressWarnings("unchecked")
    void bootsSuccessfullyWithEmptySaslProperties() {
        this.contextRunner.withPropertyValues(
                "spring.kafka.producer.security.protocol=PLAINTEXT",
                "spring.kafka.producer.properties.sasl.mechanism=",
                "spring.kafka.producer.properties.sasl.jaas.config="
        ).run((context) -> {
            assertThat(context).hasNotFailed();
            ProducerFactory<?, ?> factory = context.getBean(ProducerFactory.class);
            Map<String, Object> props = ((DefaultKafkaProducerFactory<?, ?>) factory).getConfigurationProperties();

            assertThat(props).containsEntry("sasl.mechanism", "");
            assertThat(props).containsEntry("sasl.jaas.config", "");
        });
    }
}
