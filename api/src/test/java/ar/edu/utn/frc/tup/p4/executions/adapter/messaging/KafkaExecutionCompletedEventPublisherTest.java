package ar.edu.utn.frc.tup.p4.executions.adapter.messaging;

import ar.edu.utn.frc.tup.p4.executions.domain.PublishOutcome;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedData;
import org.apache.kafka.common.errors.RecordTooLargeException;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedPayload;
import ar.edu.utn.frc.tup.p4.messaging.events.PlatformEventEnvelope;
import ar.edu.utn.frc.tup.p4.messaging.events.PlatformEventsTopology;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaProducerException;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KafkaExecutionCompletedEventPublisherTest {

    @Mock
    private KafkaTemplate<String, String> kafkaTemplate;

    @Test
    void returnsConfirmedOnlyAfterKafkaAcknowledgesTheRecord() {
        CompletableFuture<SendResult<String, String>> result = CompletableFuture.completedFuture(null);
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(result);
        KafkaExecutionCompletedEventPublisher publisher = publisher(1000);

        PublishOutcome outcome = publisher.publishAndConfirm("execution-1", "{\"type\":\"completed\"}", null, null, null);

        assertThat(outcome).isEqualTo(PublishOutcome.CONFIRMED);
        verify(kafkaTemplate).send(any(ProducerRecord.class));
    }

    /** HU-7.1-T3: the extended envelope goes out byte for byte, keyed by executionId (not by attemptId). */
    @Test
    void sendsTheExtendedEnvelopeUntouchedKeyedByExecutionId() throws Exception {
        String executionId = "550e8400-e29b-41d4-a716-446655440000";
        String envelope = new ObjectMapper().writeValueAsString(new PlatformEventEnvelope<>(
                "7d2c5e1a-9b3f-4c8d-a1e2-3f4b5c6d7e8f", PlatformEventsTopology.PLATFORM_EVENT_TYPE,
                PlatformEventsTopology.PLATFORM_EVENT_VERSION, "2026-10-08T18:00:01Z", "tema-06-sandbox-service",
                ExecutionCompletedPayload.from(new ExecutionCompletedData(executionId, "idem-1", "student-1",
                        "course-1", "COMPLETED", "java21-junit", "2026-10-08T18:00:00Z", "attempt-7",
                        "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132",
                        new ExecutionCompletedData.Score(new BigDecimal("87.50"), new BigDecimal("100"))))));
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        PublishOutcome outcome = publisher(1000).publishAndConfirm(executionId, envelope, null, null, null);

        assertThat(outcome).isEqualTo(PublishOutcome.CONFIRMED);
        var sentRecord = org.mockito.ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(sentRecord.capture());
        assertThat(sentRecord.getValue().key()).isEqualTo(executionId);
        assertThat(sentRecord.getValue().value()).isEqualTo(envelope);
    }

    @Test
    void publishesOrganizationAndCorrelationKafkaHeaders() {
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        PublishOutcome outcome = publisher(1000)
                .publishAndConfirm("execution-4", "{}", "org-1", "00-trace", "req-1");

        assertThat(outcome).isEqualTo(PublishOutcome.CONFIRMED);
        var sentRecord = org.mockito.ArgumentCaptor.forClass(ProducerRecord.class);
        verify(kafkaTemplate).send(sentRecord.capture());
        assertThat(new String(sentRecord.getValue().headers().lastHeader("organization_id").value(),
                StandardCharsets.UTF_8)).isEqualTo("org-1");
        assertThat(new String(sentRecord.getValue().headers().lastHeader("traceparent").value(),
                StandardCharsets.UTF_8)).isEqualTo("00-trace");
        assertThat(new String(sentRecord.getValue().headers().lastHeader("X-Request-Id").value(),
                StandardCharsets.UTF_8)).isEqualTo("req-1");
    }

    /** Issue #546: un registro que el broker rechaza no es una caída; reintentarlo no lo arregla. */
    /** Como en producción, KafkaTemplate envuelve el error de Kafka en una KafkaProducerException. */
    private static KafkaProducerException wrapped(final Throwable kafkaError) {
        return new KafkaProducerException(
                new ProducerRecord<>("completed-topic", "execution-2", "{}"), "Failed to send", kafkaError);
    }

    @Test
    void classifiesANonRetriableKafkaCauseAsRejected() {
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(wrapped(new RecordTooLargeException("too large"))));

        PublishOutcome outcome = publisher(1000).publishAndConfirm("execution-2", "{}", null, null, null);

        assertThat(outcome).isEqualTo(PublishOutcome.REJECTED);
    }

    @Test
    void classifiesARetriableKafkaCauseAsBrokerUnavailable() {
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(
                        wrapped(new org.apache.kafka.common.errors.TimeoutException("metadata not available"))));

        PublishOutcome outcome = publisher(1000).publishAndConfirm("execution-2", "{}", null, null, null);

        assertThat(outcome).isEqualTo(PublishOutcome.BROKER_UNAVAILABLE);
    }

    @Test
    void classifiesANetworkErrorAsBrokerUnavailable() {
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(
                        wrapped(new org.apache.kafka.common.errors.NetworkException("connection lost"))));

        assertThat(publisher(1000).publishAndConfirm("execution-2", "{}", null, null, null))
                .isEqualTo(PublishOutcome.BROKER_UNAVAILABLE);
    }

    /** KafkaTemplate lanza KafkaException("Send failed", causa) cuando el envío ya falló al volver de send. */
    @Test
    void classifiesASynchronousSendFailureByItsCauseChain() {
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenThrow(new KafkaException("Send failed",
                        new org.apache.kafka.common.errors.TimeoutException("Topic not present in metadata")));

        assertThat(publisher(1000).publishAndConfirm("execution-2", "{}", null, null, null))
                .isEqualTo(PublishOutcome.BROKER_UNAVAILABLE);
    }

    @Test
    void classifiesASynchronousNonRetriableFailureAsRejected() {
        when(kafkaTemplate.send(any(ProducerRecord.class)))
                .thenThrow(new KafkaException("Send failed", new RecordTooLargeException("too large")));

        assertThat(publisher(1000).publishAndConfirm("execution-2", "{}", null, null, null)).isEqualTo(PublishOutcome.REJECTED);
    }

    @Test
    @SuppressWarnings("unchecked")
    void classifiesTheConfirmationTimeoutAsBrokerUnavailable() throws Exception {
        CompletableFuture<SendResult<String, String>> future = mock(CompletableFuture.class);
        when(future.get(anyLong(), any(TimeUnit.class))).thenThrow(new TimeoutException("no ack"));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(future);

        assertThat(publisher(1000).publishAndConfirm("execution-2", "{}", null, null, null))
                .isEqualTo(PublishOutcome.BROKER_UNAVAILABLE);
    }

    @Test
    void rejectsNonPositiveConfirmationTimeout() {
        assertThatThrownBy(() -> publisher(0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mayor que cero");
    }

    @Test
    @SuppressWarnings("unchecked")
    void returnsBrokerUnavailableWhenThreadIsInterrupted() throws Exception {
        CompletableFuture<SendResult<String, String>> future = mock(CompletableFuture.class);
        when(future.get(anyLong(), any(TimeUnit.class))).thenThrow(new InterruptedException("interrupted"));
        when(kafkaTemplate.send(any(ProducerRecord.class))).thenReturn(future);

        try {
            PublishOutcome outcome = publisher(1000).publishAndConfirm("execution-3", "{}", null, null, null);

            assertThat(outcome).isEqualTo(PublishOutcome.BROKER_UNAVAILABLE);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted(); // limpia el flag en finally para asegurar que no contamine tests subsiguientes
        }
    }

    @Test
    void rejectsNullExecutionId() {
        KafkaExecutionCompletedEventPublisher publisher = publisher(1000);
        assertThatThrownBy(() -> publisher.publishAndConfirm(null, "{}", null, null, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("executionId no puede ser nulo");
    }

    @Test
    void rejectsNullPayloadJson() {
        KafkaExecutionCompletedEventPublisher publisher = publisher(1000);
        assertThatThrownBy(() -> publisher.publishAndConfirm("execution-1", null, null, null, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("payloadJson no puede ser nulo");
    }

    @Test
    void rejectsNullTemplateInConstructor() {
        assertThatThrownBy(() -> new KafkaExecutionCompletedEventPublisher(null, "topic", 1000))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("template no puede ser nulo");
    }

    @Test
    void defaultTopicIsThePlatformSharedSandboxEventsTopic() {
        assertThat(PlatformEventsTopology.DEFAULT_TOPIC).isEqualTo("sandbox.events");
    }

    @Test
    void rejectsNullTopicInConstructor() {
        assertThatThrownBy(() -> new KafkaExecutionCompletedEventPublisher(kafkaTemplate, null, 1000))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("topic no puede ser nulo");
    }

    private KafkaExecutionCompletedEventPublisher publisher(final long timeoutMs) {
        return new KafkaExecutionCompletedEventPublisher(kafkaTemplate, "completed-topic", timeoutMs);
    }
}
