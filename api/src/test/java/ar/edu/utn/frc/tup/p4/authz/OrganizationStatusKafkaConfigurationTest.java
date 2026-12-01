package ar.edu.utn.frc.tup.p4.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.MessageListenerContainer;

/** Retry then dead-letter behaviour of the organization lifecycle listener. */
@SuppressWarnings("unchecked")
class OrganizationStatusKafkaConfigurationTest {

    private static final String DEAD_LETTER_TOPIC = "app.test.users.dlt";
    private static final long RETRIES = 2;

    private final KafkaTemplate<String, String> template = mock(KafkaTemplate.class);
    private final Consumer<?, ?> consumer = mock(Consumer.class);
    private final MessageListenerContainer container = mock(MessageListenerContainer.class);
    private final ConsumerRecord<String, String> record =
            new ConsumerRecord<>("users.events", 0, 7L, "key", "{}");

    @Test
    void retriesThenPublishesTheRecordToTheConfiguredDeadLetterTopic() {
        when(template.send(any(ProducerRecord.class))).thenReturn(CompletableFuture.completedFuture(null));
        when(container.isRunning()).thenReturn(true);
        final DefaultErrorHandler handler = new OrganizationStatusKafkaConfiguration()
                .organizationStatusErrorHandler(template, DEAD_LETTER_TOPIC, 0L, RETRIES);
        final IllegalStateException failure = new IllegalStateException("missing organization");

        for (int attempt = 0; attempt < RETRIES; attempt++) {
            assertThatThrownBy(() -> handler.handleRemaining(failure, List.of(record), consumer, container))
                    .isInstanceOf(RuntimeException.class);
            verify(template, never()).send(any(ProducerRecord.class));
        }
        handler.handleRemaining(failure, List.of(record), consumer, container);

        final ArgumentCaptor<ProducerRecord<String, String>> sent = ArgumentCaptor.forClass(ProducerRecord.class);
        verify(template).send(sent.capture());
        assertThat(sent.getValue().topic()).isEqualTo(DEAD_LETTER_TOPIC);
        assertThat(sent.getValue().value()).isEqualTo("{}");
    }
}
