package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Fila JPA de la tabla outbox_messages (T-01-03). Quien la escribe no publica:
 * el {@code OutboxRelay} la lee y la envía a Kafka (06-api.md §8.1, §8.2).
 */
@Entity
@Table(name = "outbox_messages")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class OutboxMessageEntity {

    /** Maximum size of a W3C traceparent header. */
    private static final int TRACEPARENT_MAX_LENGTH = 55;

    /** Maximum size retained for the request identifier. */
    private static final int REQUEST_ID_MAX_LENGTH = 64;

    /** Estado inicial de todo mensaje recién escrito, antes del relay. */
    public static final String PENDING_STATUS = "PENDING";

    /** Estado del mensaje una vez confirmada la publicación por el relay. */
    public static final String PUBLISHED_STATUS = "PUBLISHED";

    /**
     * Estado cuando el mensaje supera el máximo de reintentos y pasa
     * a cuarentena (issue #397).
     */
    public static final String QUARANTINED_STATUS = "QUARANTINED";

    /** Identificador de la fila de outbox. */
    @Id
    private UUID id;

    /** Ejecución a la que pertenece este mensaje. */
    @Column(name = "aggregate_id", nullable = false)
    private UUID aggregateId;

    /** Owning organization copied from the execution at close time. */
    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    /** W3C trace context captured when the execution was accepted. */
    @Column(name = "traceparent", length = TRACEPARENT_MAX_LENGTH)
    private String traceparent;

    /** Request identifier captured when the execution was accepted. */
    @Column(name = "request_id", length = REQUEST_ID_MAX_LENGTH)
    private String requestId;

    /** Tipo del agregado, siempre "Execution" para T-01-06. */
    @Column(name = "aggregate_type", nullable = false)
    private String aggregateType;

    /** Tipo del mensaje (hoy "ExecutionCompleted"). */
    @Column(nullable = false)
    private String type;

    /** Payload serializado en JSON. */
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.JSON)
    @Column(nullable = false)
    private String payload;

    /** Estado de publicación del mensaje. */
    @Column(nullable = false)
    private String status;

    /**
     * Momento en que el relay confirmó la publicación (T-01-08); nulo si
     * está pendiente.
     */
    @Column(name = "published_at")
    private Instant publishedAt;

    /**
     * Momento en que se registró el mensaje en el outbox.
     */
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    /**
     * Cantidad de reintentos fallidos realizados por el relay (issue #397).
     */
    @Column(nullable = false)
    private int attempts;

    /**
     * Detalle del último error ocurrido durante el procesamiento (issue #397).
     */
    @Column(name = "last_error")
    private String lastError;

    /**
     * Momento en que la fila entró en cuarentena permanente (issue #397).
     */
    @Column(name = "quarantined_at")
    private Instant quarantinedAt;

    /**
     * Instante antes del cual el relay no vuelve a tomar la fila tras un fallo
     * transitorio; nulo si no hay un reintento programado (issue #563).
     */
    @Column(name = "next_retry_at")
    private Instant nextRetryAt;

    /**
     * Fallos transitorios consecutivos (broker, red, base); alimenta el backoff y
     * no cuenta para el tope de {@code attempts} (issue #563).
     */
    @Column(name = "transient_failures", nullable = false)
    private int transientFailures;

    /**
     * Marca la fila como publicada y transiciona el estado a PUBLISHED. El
     * relay solo debe llamar esto tras la confirmación del publicador
     * (publisher confirm), nunca al simple retorno del envío (06-api.md §6).
     *
     * @param when el instante en que se confirmó la publicación
     */
    @SuppressWarnings("PMD.NullAssignment")
    public void markPublished(final Instant when) {
        this.publishedAt = Objects.requireNonNull(when, "when cannot be null");
        this.status = PUBLISHED_STATUS;
        this.nextRetryAt = null;
    }

    /**
     * Registra un intento fallido incrementando el contador y actualizando el último error.
     *
     * @param error detalle del error ocurrido
     */
    public void recordAttemptFailure(final String error) {
        this.attempts++;
        this.lastError = error;
    }

    /**
     * Pone la fila en estado de cuarentena persistente tras alcanzar el tope de reintentos.
     *
     * @param when instante en que entra en cuarentena
     * @param error detalle del último error ocurrido
     */
    public void markQuarantined(final Instant when, final String error) {
        this.attempts++;
        this.status = QUARANTINED_STATUS;
        this.quarantinedAt = Objects.requireNonNull(when, "when cannot be null");
        this.lastError = error;
    }

    /**
     * Registra un fallo transitorio: la fila sigue pendiente, no suma a {@code attempts}
     * y queda fuera de la selección del relay hasta {@code retryAt} (issue #563).
     *
     * @param error detalle del error ocurrido
     * @param retryAt instante a partir del cual el relay puede volver a tomar la fila
     */
    public void recordTransientFailure(final String error, final Instant retryAt) {
        this.transientFailures++;
        this.lastError = error;
        this.nextRetryAt = Objects.requireNonNull(retryAt, "retryAt cannot be null");
    }
}
