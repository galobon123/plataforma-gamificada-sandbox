package ar.edu.utn.frc.tup.p4.executions.adapter.messaging;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Fails the startup when the Kafka bootstrap servers are missing.
 */
@Component
public class KafkaBootstrapServersValidator {

    /**
     * @param bootstrapServers value of spring.kafka.bootstrap-servers
     */
    public KafkaBootstrapServersValidator(
            @Value("${spring.kafka.bootstrap-servers:}") final String bootstrapServers) {
        if (bootstrapServers == null || bootstrapServers.isBlank() || bootstrapServers.contains("${")) {
            throw new IllegalStateException(
                    "spring.kafka.bootstrap-servers must not be blank: set SPRING_KAFKA_BOOTSTRAP_SERVERS");
        }
    }
}
