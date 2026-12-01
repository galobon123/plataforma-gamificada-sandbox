package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.executions.adapter.metrics.OutboxRelayMetrics;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.OutboxMessageEntity;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataOutboxRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.PublishOutcome;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCompletedEventPublisher;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedEvent;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedPayload;
import ar.edu.utn.frc.tup.p4.messaging.events.PlatformEventEnvelope;
import ar.edu.utn.frc.tup.p4.messaging.events.PlatformEventsTopology;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Relay del outbox (T-01-08): corre solo en la {@code api} (06-api.md §6),
 * lee las filas pendientes, publica el evento a Kafka y marca
 * {@code published_at} solo tras la confirmación del publicador. Solo
 * retransmite {@code ExecutionCompleted}: las filas históricas de otros
 * tipos (p.ej. {@code WorkRequested} de la cola RabbitMQ retirada) no las
 * devuelve el repositorio y quedan sin publicar, ver
 * {@code SpringDataOutboxRepository}.
 *
 * <p>Aísla la interacción con la base de datos de la comunicación de red con
 * Kafka (issue #250): la consulta de pendientes y la actualización de
 * {@code published_at} corren en transacciones acotadas vía
 * {@link TransactionTemplate}, evitando retener conexiones de HikariCP durante
 * el envío y confirmación del evento por TCP.
 *
 * <p>Se puede apagar con {@code app.outbox.relay.enabled=false}: útil en
 * tests de contexto completo que no quieren publicar a un broker real
 * (p.ej. {@code ExecutionNotificationHu10IntegrationTest}). En producción la
 * propiedad no está definida y el relay corre (matchIfMissing).
 *
 * <p>El mensaje Kafka de {@code ExecutionCompleted} se envía en el sobre de
 * plataforma de seis campos ({@link PlatformEventEnvelope}, issue #122),
 * construido a partir del {@link ExecutionCompletedEvent} (CloudEvents)
 * almacenado sin cambios en la fila de outbox: {@code eventId} toma el
 * {@code id} del evento almacenado, de modo que un reintento de la misma
 * fila conserva el mismo {@code eventId}.
 *
 * <p>Las claves JSON del mensaje Kafka van en snake_case ({@code event_id},
 * {@code execution_id}, ...; {@code contratos-kafka} v8, issue 273). La fila
 * de outbox sigue en camelCase y se lee sin migrar: el payload se traduce al
 * publicar con {@link ExecutionCompletedPayload}.
 */
@Component
@ConditionalOnProperty(name = "app.outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
@SuppressWarnings("PMD.InvalidLogMessageFormat")
public class OutboxRelay {

    /** Logger de la clase. */
    private static final Logger LOG = LoggerFactory.getLogger(OutboxRelay.class);

    /** Tipo de evento terminal publicado en el bus de la plataforma. */
    private static final String EXECUTION_COMPLETED_TYPE = "ExecutionCompleted";

    /** Espera inicial por defecto tras un fallo transitorio (milisegundos). */
    private static final long DEFAULT_RETRY_INITIAL_DELAY_MS = 5_000L;

    /** Tope por defecto de la espera entre reintentos transitorios (milisegundos). */
    private static final long DEFAULT_RETRY_MAX_DELAY_MS = 300_000L;

    /** Repositorio Spring Data del outbox. */
    private final SpringDataOutboxRepository outboxRepository;

    /** Publicador de eventos terminales hacia Kafka. */
    private final ExecutionCompletedEventPublisher executionCompletedPublisher;

    /** Deserializador JSON del payload. */
    private final ObjectMapper objectMapper;

    /** Identificador del servicio productor en el sobre de plataforma (issue #122). */
    private final String producerId;

    /** Abre transacciones acotadas sin retener conexiones durante I/O de red (issue #250). */
    private final TransactionTemplate transactions;

    /** Cantidad máxima de filas de outbox leídas por ciclo. */
    private final int batchSize;

    /** Rastreador y persistidor de filas venenosas en cuarentena (issue #397). */
    private final OutboxPoisonRows poisonRows;

    /** Espera creciente entre reintentos de una fila con fallos transitorios (issue #563). */
    private OutboxRetryBackoff retryBackoff = new OutboxRetryBackoff(
            Duration.ofMillis(DEFAULT_RETRY_INITIAL_DELAY_MS), Duration.ofMillis(DEFAULT_RETRY_MAX_DELAY_MS));

    /** Métricas del relay para observar fallas de publicación (issue #558). */
    private OutboxRelayMetrics metrics;

    /** Source of the {@code published_at} timestamp. */
    private Clock clock = Clock.systemUTC();

    /**
     * @param springDataOutboxRepository el repositorio Spring Data del outbox
     * @param completedEventPublisher el publicador de eventos terminales
     * @param jacksonObjectMapper el deserializador JSON del payload
     * @param transactionManager administrador de transacciones para aislar I/O de red
     * @param kafkaProducerId identificador del productor para el sobre de plataforma
     * @param outboxBatchSize cantidad máxima de filas a leer por ciclo
     * @param maxAttempts máximo de intentos fallidos antes de cuarentena
     */
    @Autowired
    public OutboxRelay(final SpringDataOutboxRepository springDataOutboxRepository,
                       final ExecutionCompletedEventPublisher completedEventPublisher,
                       final ObjectMapper jacksonObjectMapper,
                       final PlatformTransactionManager transactionManager,
                       @Value("${app.kafka.producer-id:" + PlatformEventsTopology.DEFAULT_PRODUCER_ID + "}")
                       final String kafkaProducerId,
                       @Value("${app.outbox.relay.batch-size:100}")
                       final int outboxBatchSize,
                       @Value("${app.outbox.relay.max-attempts:5}")
                       final int maxAttempts) {
        if (outboxBatchSize <= 0) {
            throw new IllegalArgumentException("app.outbox.relay.batch-size must be positive");
        }
        if (maxAttempts <= 0) {
            throw new IllegalArgumentException("app.outbox.relay.max-attempts must be positive");
        }
        this.outboxRepository = Objects.requireNonNull(springDataOutboxRepository, "springDataOutboxRepository");
        this.executionCompletedPublisher = Objects.requireNonNull(completedEventPublisher, "completedEventPublisher");
        this.objectMapper = Objects.requireNonNull(jacksonObjectMapper, "jacksonObjectMapper");
        this.producerId = Objects.requireNonNull(kafkaProducerId, "kafkaProducerId");
        this.transactions = new TransactionTemplate(
                Objects.requireNonNull(transactionManager, "transactionManager"));
        this.batchSize = outboxBatchSize;
        this.poisonRows = new OutboxPoisonRows(
                springDataOutboxRepository, transactionManager, this.clock, maxAttempts);
    }

    /**
     * Reemplaza el reloj usado para {@code published_at}; Spring inyecta el bean {@link Clock}
     * y las pruebas pueden fijar uno propio.
     *
     * @param relayClock el reloj a usar
     */
    @Autowired(required = false)
    void setClock(final Clock relayClock) {
        this.clock = Objects.requireNonNull(relayClock, "relayClock");
        this.poisonRows.setClock(relayClock);
    }

    /**
     * Inyecta opcionalmente las métricas del relay (issue #558).
     *
     * @param outboxRelayMetrics métricas de publicación de outbox
     */
    @Autowired(required = false)
    public void setMetrics(final OutboxRelayMetrics outboxRelayMetrics) {
        this.metrics = outboxRelayMetrics;
    }

    /**
     * Fija la espera entre reintentos de una fila con fallos transitorios (issue #563); Spring
     * inyecta las propiedades y las pruebas pueden fijar las suyas.
     *
     * @param retryInitialDelayMs espera tras el primer fallo transitorio, en milisegundos
     * @param retryMaxDelayMs tope de la espera entre reintentos transitorios, en milisegundos
     */
    @Autowired
    void setRetryDelays(
            @Value("${app.outbox.relay.retry-initial-delay-ms:" + DEFAULT_RETRY_INITIAL_DELAY_MS + "}")
            final long retryInitialDelayMs,
            @Value("${app.outbox.relay.retry-max-delay-ms:" + DEFAULT_RETRY_MAX_DELAY_MS + "}")
            final long retryMaxDelayMs) {
        this.retryBackoff = new OutboxRetryBackoff(
                Duration.ofMillis(retryInitialDelayMs), Duration.ofMillis(retryMaxDelayMs));
    }

    /**
     * Un ciclo del relay: lee lo pendiente en una transacción acotada (el lock
     * solo cubre esa selección, no hasta marcar {@code published_at}), publica cada fila en Kafka
     * fuera de cualquier transacción de base de datos para no retener conexiones del
     * pool durante I/O de red (issue #250), y marca {@code published_at} tras la
     * confirmación en una transacción individual. Si el proceso muere en cualquier
     * punto antes de marcar {@code published_at}, el próximo ciclo la vuelve a tomar
     * y publicar (entrega at-least-once, 06-api.md §6).
     *
     * <p>Si el broker no está disponible el ciclo termina ahí y el resto del lote queda para el
     * próximo (issue #546): insistir con cada fila retendría el hilo del scheduler hasta lote x
     * timeout de confirmación. Una fila que falla por otra causa no corta el lote: un payload
     * corrupto va a la cuarentena y un registro rechazado por Kafka se reintenta con backoff (#563).
     */
    @Scheduled(fixedDelayString = "${app.outbox.relay.fixed-delay-ms:3000}")
    public void relayPendingMessages() {
        final List<OutboxMessageEntity> pending = transactions.execute(
                status -> outboxRepository.findPendingOrderedByCreatedAtSkipLocked(batchSize, clock.instant()));
        if (pending == null) {
            return;
        }
        for (final OutboxMessageEntity row : pending) {
            if (!relay(row)) {
                LOG.warn("Kafka no confirmó la fila {} de outbox: se corta el ciclo y el resto del lote "
                        + "queda pendiente", row.getId());
                return;
            }
        }
    }

    /**
     * Publica una fila. Un fallo de contrato (payload no deserializable) suma {@code attempts} y
     * termina en cuarentena; cualquier otro fallo es transitorio: la fila sigue {@code PENDING} y
     * se reintenta con backoff sin contar para {@code max-attempts} (issue #563).
     *
     * @param row fila pendiente a publicar
     * @return {@code false} si el broker no está disponible (el ciclo debe cortarse, issue #546)
     */
    private boolean relay(final OutboxMessageEntity row) {
        if (OutboxMessageEntity.QUARANTINED_STATUS.equals(row.getStatus())
                || poisonRows.isQuarantined(row.getId())) {
            return true;
        }
        try {
            switch (row.getType()) {
                case EXECUTION_COMPLETED_TYPE -> {
                    return relayExecutionCompleted(row);
                }
                default -> LOG.error("El repositorio devolvió un tipo de outbox no soportado: {} (fila {})",
                        row.getType(), row.getId());
            }
        } catch (OutboxContractViolationException ex) {
            if (metrics != null) {
                metrics.recordPublishFailure();
            }
            boolean justQuarantined = poisonRows.recordFailure(row, ex.getMessage());
            if (justQuarantined) {
                LOG.error("Fila {} de outbox puesta en cuarentena permanente por alcanzar maximo de reintentos. "
                        + "Ultimo error: {}", row.getId(), ex.getMessage(), ex);
            } else {
                LOG.error("Fallo al deserializar o despachar mensaje de outbox id {}: {}",
                        row.getId(), ex.getMessage(), ex);
            }
        } catch (Exception ex) {
            if (metrics != null) {
                metrics.recordPublishFailure();
            }
            recordTransientFailure(row, describe(ex));
        }
        return true;
    }

    private boolean relayExecutionCompleted(final OutboxMessageEntity row) {
        ExecutionCompletedEvent storedEvent = deserialize(row.getPayload(), ExecutionCompletedEvent.class);
        if (storedEvent == null || storedEvent.data() == null || storedEvent.data().executionId() == null) {
            throw new OutboxContractViolationException(
                    "El payload de ExecutionCompleted no trae data.executionId (fila " + row.getId() + ")");
        }
        ExecutionCompletedEvent event = OutboxDurableContext.apply(storedEvent, row);
        UUID organizationId = OutboxDurableContext.organizationOf(row);
        String envelopeJson = serializePlatformEnvelope(event, organizationId);
        final PublishOutcome outcome = executionCompletedPublisher.publishAndConfirm(
                event.data().executionId(), envelopeJson, organizationId.toString(), row.getTraceparent(),
                row.getRequestId());
        if (outcome == PublishOutcome.REJECTED) {
            // Rechazo del registro: no es una caída del broker, no corta el lote; sale por el
            // camino de fallo transitorio de #563 (backoff por fila, sin cuarentena).
            throw new IllegalStateException("Kafka rechazó el registro de la fila " + row.getId());
        }
        final boolean confirmed = outcome == PublishOutcome.CONFIRMED;
        if (!confirmed && metrics != null) {
            // issue #558: el broker no confirmó la publicación; el rechazo ya se contó en el catch.
            metrics.recordPublishFailure();
        }
        markPublishedWhenConfirmed(row, confirmed);
        return confirmed;
    }

    /**
     * Construye el sobre de plataforma de seis campos (issue #122) a partir del
     * evento CloudEvents almacenado en el outbox y lo serializa a JSON. El
     * {@code eventId} del sobre toma el {@code id} del evento almacenado, para
     * que un reintento de la misma fila conserve el mismo {@code eventId}.
     *
     * @param event evento {@code ExecutionCompleted} deserializado de la fila de outbox
     * @param organizationId organización dueña de la ejecución
     * @return el sobre de plataforma serializado en JSON
     */
    private String serializePlatformEnvelope(final ExecutionCompletedEvent event, final UUID organizationId) {
        try {
            PlatformEventEnvelope<ExecutionCompletedPayload> envelope = new PlatformEventEnvelope<>(
                    event.id(),
                    PlatformEventsTopology.PLATFORM_EVENT_TYPE,
                    PlatformEventsTopology.PLATFORM_EVENT_VERSION,
                    event.time(),
                    producerId,
                    ExecutionCompletedPayload.from(event.data()),
                    organizationId.toString());
            return objectMapper.writeValueAsString(envelope);
        } catch (JsonProcessingException | RuntimeException e) {
            throw new OutboxContractViolationException(
                    "No se pudo armar o serializar el sobre de plataforma para ExecutionCompleted", e);
        }
    }

    private void markPublishedWhenConfirmed(final OutboxMessageEntity row, final boolean confirmed) {
        if (!confirmed) {
            recordTransientFailure(row, "El broker no confirmó la publicación de ExecutionCompleted");
            return;
        }
        transactions.executeWithoutResult(
                status -> outboxRepository.markPublished(row.getId(), clock.instant()));
        poisonRows.recordSuccess(row.getId());
    }

    private <T> T deserialize(final String payload, final Class<T> eventType) {
        try {
            return objectMapper.readValue(payload, eventType);
        } catch (JsonProcessingException e) {
            throw new OutboxContractViolationException(
                    "No se pudo deserializar " + eventType.getSimpleName() + " del outbox", e);
        }
    }

    /**
     * Deja la fila {@code PENDING} con la próxima espera de reintento (issue #563). Recarga la
     * fila en la misma transacción para no persistir estado en memoria que quedó a medias (por
     * ejemplo un {@code markPublished} cuya transacción falló). Nunca lanza: si la base también
     * está caída se loguea y la fila vuelve a intentarse en el próximo ciclo.
     *
     * @param row fila que no se pudo publicar
     * @param reason detalle del fallo para {@code last_error}
     */
    private void recordTransientFailure(final OutboxMessageEntity row, final String reason) {
        try {
            Instant retryAt = transactions.execute(status -> outboxRepository.findById(row.getId())
                    .map(fresh -> scheduleRetry(fresh, reason))
                    .orElse(null));
            LOG.warn("Fallo transitorio al publicar la fila {} de outbox, se reintenta a las {}: {}",
                    row.getId(), retryAt, reason);
        } catch (RuntimeException ex) {
            LOG.error("No se pudo registrar el fallo transitorio de la fila {} de outbox: {}",
                    row.getId(), ex.getMessage(), ex);
        }
    }

    private Instant scheduleRetry(final OutboxMessageEntity fresh, final String reason) {
        Instant retryAt = clock.instant().plus(retryBackoff.delayFor(fresh.getTransientFailures() + 1));
        fresh.recordTransientFailure(reason, retryAt);
        outboxRepository.save(fresh);
        return retryAt;
    }

    private static String describe(final Exception ex) {
        return ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
    }
}
