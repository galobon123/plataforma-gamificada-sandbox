package ar.edu.utn.frc.tup.p4.authz;

import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

/** Kafka retry and dead-letter wiring for organization lifecycle events. */
@Configuration
@ConditionalOnProperty(name = "app.multi-org.events.enabled", havingValue = "true")
public class OrganizationStatusKafkaConfiguration {

    /** Listener factory dedicated to Users organization lifecycle messages. */
    public static final String CONTAINER_FACTORY = "organizationStatusContainerFactory";

    /**
     * Retries listener failures, then moves them to the configured dead-letter topic.
     *
     * @param kafkaTemplate producer used to publish to the dead-letter topic
     * @param deadLetterTopic topic that receives records whose retries are exhausted
     * @param retryIntervalMs wait between retries in milliseconds
     * @param retries number of retries before dead-lettering
     * @return the error handler of the lifecycle listener
     */
    @Bean
    public DefaultErrorHandler organizationStatusErrorHandler(
            final KafkaTemplate<String, String> kafkaTemplate,
            @Value("${app.multi-org.events.dead-letter-topic:users.events.DLT}") final String deadLetterTopic,
            @Value("${app.multi-org.events.retry-interval-ms:1000}") final long retryIntervalMs,
            @Value("${app.multi-org.events.retries:2}") final long retries) {
        final DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, failure) -> new TopicPartition(deadLetterTopic, -1));
        return new DefaultErrorHandler(recoverer, new FixedBackOff(retryIntervalMs, retries));
    }

    /**
     * Container factory applies retry and dead-letter behavior only to the lifecycle listener. Its string
     * consumer factory is built here and not exposed as a bean, so it never replaces the auto-configured one.
     *
     * @param properties Spring Boot Kafka properties
     * @param organizationStatusErrorHandler retry and dead-letter handler
     * @return the container factory of the lifecycle listener
     */
    @Bean(CONTAINER_FACTORY)
    public ConcurrentKafkaListenerContainerFactory<String, String> organizationStatusContainerFactory(
            final KafkaProperties properties,
            final DefaultErrorHandler organizationStatusErrorHandler) {
        final ConcurrentKafkaListenerContainerFactory<String, String> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(properties.buildConsumerProperties(),
                new StringDeserializer(), new StringDeserializer()));
        factory.setCommonErrorHandler(organizationStatusErrorHandler);
        return factory;
    }
}
