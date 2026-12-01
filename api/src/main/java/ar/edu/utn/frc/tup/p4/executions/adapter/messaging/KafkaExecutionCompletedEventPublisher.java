package ar.edu.utn.frc.tup.p4.executions.adapter.messaging;

import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCompletedEventPublisher;
import ar.edu.utn.frc.tup.p4.executions.domain.PublishOutcome;
import ar.edu.utn.frc.tup.p4.messaging.events.PlatformEventsTopology;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.errors.RetriableException;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Adaptador Kafka para eventos de finalización de ejecuciones.
 */
@Component
public class KafkaExecutionCompletedEventPublisher implements ExecutionCompletedEventPublisher {

    /** Logger de la clase. */
    private static final Logger LOG = LoggerFactory.getLogger(KafkaExecutionCompletedEventPublisher.class);

    /** Tope de profundidad al recorrer la cadena de causas de un error de envío. */
    private static final int MAX_CAUSE_DEPTH = 10;

    /** Cliente Kafka configurado por Spring Boot. */
    private final KafkaTemplate<String, String> kafkaTemplate;

    /** Topic versionado de eventos de ejecución finalizada. */
    private final String topic;

    /** Tiempo máximo de espera por la confirmación del broker. */
    private final long confirmTimeoutMs;

    /**
     * @param template cliente Kafka
     * @param executionCompletedTopic topic de eventos de finalización
     * @param publisherConfirmTimeoutMs timeout de confirmación en milisegundos
     */
    public KafkaExecutionCompletedEventPublisher(
            final KafkaTemplate<String, String> template,
            @Value("${app.kafka.topics.execution-completed:" + PlatformEventsTopology.DEFAULT_TOPIC + "}")
            final String executionCompletedTopic,
            @Value("${app.kafka.publisher.confirm-timeout-ms:5000}")
            final long publisherConfirmTimeoutMs) {
        this.kafkaTemplate = Objects.requireNonNull(template, "template no puede ser nulo");
        this.topic = Objects.requireNonNull(executionCompletedTopic, "topic no puede ser nulo");
        if (publisherConfirmTimeoutMs <= 0) {
            throw new IllegalArgumentException("publisherConfirmTimeoutMs debe ser mayor que cero");
        }
        this.confirmTimeoutMs = publisherConfirmTimeoutMs;
    }

    /** Publishes the completion event with organization and request correlation headers.
     * @param executionId Kafka key and public execution identifier
     * @param payloadJson serialized completion event
     * @param organizationId owning organization header
     * @param traceparent W3C trace context header
     * @param requestId request identifier header
     * @return the broker publication outcome
     */
    @Override
    public PublishOutcome publishAndConfirm(final String executionId, final String payloadJson,
                                            final String organizationId, final String traceparent,
                                            final String requestId) {
        Objects.requireNonNull(executionId, "executionId no puede ser nulo");
        Objects.requireNonNull(payloadJson, "payloadJson no puede ser nulo");
        try {
            final List<Header> headers = new ArrayList<>();
            addHeader(headers, "organization_id", organizationId);
            addHeader(headers, "traceparent", traceparent);
            addHeader(headers, "X-Request-Id", requestId);
            final ProducerRecord<String, String> record = new ProducerRecord<>(topic, null, null,
                    executionId, payloadJson, headers);
            kafkaTemplate.send(record)
                    .get(confirmTimeoutMs, TimeUnit.MILLISECONDS);
            return PublishOutcome.CONFIRMED;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            LOG.warn("Publicación de ExecutionCompleted interrumpida para la ejecución {}", executionId);
            return PublishOutcome.BROKER_UNAVAILABLE;
        } catch (TimeoutException ex) {
            LOG.warn("Kafka no confirmó a tiempo ExecutionCompleted para la ejecución {}", executionId);
            return PublishOutcome.BROKER_UNAVAILABLE;
        } catch (ExecutionException | RuntimeException ex) {
            return classify(executionId, ex);
        }
    }

    private static void addHeader(final List<Header> headers, final String name, final String value) {
        if (value != null && !value.isBlank()) {
            headers.add(new RecordHeader(name, value.getBytes(StandardCharsets.UTF_8)));
        }
    }

    /**
     * Una causa reintentable de Kafka (timeout, red, réplicas insuficientes) es indisponibilidad
     * del broker; cualquier otra (registro demasiado grande, serialización, topic inválido) es un
     * rechazo del registro que reintentar no arregla (issue #546).
     *
     * @param executionId ejecución cuyo evento falló, solo para el log
     * @param ex error del envío
     * @return la clasificación del fallo
     */
    private static PublishOutcome classify(final String executionId, final Exception ex) {
        if (hasRetriableCause(ex)) {
            LOG.warn("Kafka no disponible al publicar ExecutionCompleted para la ejecución {}: {}",
                    executionId, ex.getMessage());
            return PublishOutcome.BROKER_UNAVAILABLE;
        }
        LOG.warn("Kafka rechazó ExecutionCompleted para la ejecución {}: {}", executionId, ex.getMessage());
        return PublishOutcome.REJECTED;
    }

    /**
     * Recorre toda la cadena de causas: {@code KafkaTemplate} completa el future con una
     * {@code KafkaProducerException} que envuelve el error de Kafka, y un {@code send} síncrono
     * fallido sale como {@code KafkaException("Send failed", causa)}. Con tope de profundidad
     * por si la cadena tuviera un ciclo.
     *
     * @param error error del envío
     * @return {@code true} si alguna causa es reintentable
     */
    private static boolean hasRetriableCause(final Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof RetriableException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }
}
