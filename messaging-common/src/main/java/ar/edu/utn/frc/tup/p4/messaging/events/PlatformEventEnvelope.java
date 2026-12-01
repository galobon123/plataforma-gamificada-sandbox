package ar.edu.utn.frc.tup.p4.messaging.events;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Objects;
import java.util.UUID;

/**
 * Platform event envelope with six required fields and an optional organization identifier.
 * Kafka keys use snake_case (SkillHub {@code contratos-kafka} v8, issue 273).
 *
 * <p>Replaces the CloudEvents 1.0 envelope only in the message actually
 * sent to Kafka; the internal outbox row still stores {@link ExecutionCompletedEvent} as CloudEvents,
 * including rows persisted before this change was deployed.
 *
 * @param eventId      id of the source event: it matches the
 *                      {@link ExecutionCompletedEvent#id()} stored in the
 *                      outbox, so that a publication retry of the
 *                      same row keeps the same {@code eventId}
 * @param eventType    canonical type of the platform event
 *                      ({@value PlatformEventsTopology#PLATFORM_EVENT_TYPE})
 * @param eventVersion version of the envelope schema
 * @param timestamp    UTC emission time of the source event, in
 *                      ISO-8601 (RFC 3339) format ending in {@code Z}
 * @param producer     id of the producing service
 *                      ({@code app.kafka.producer-id})
 * @param payload      business payload of the event
 * @param organizationId organization that owns the execution, absent for legacy rows
 * @param <T> type of the payload carried in {@code payload}
 */
@SuppressWarnings("PMD.CommentSize")
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PlatformEventEnvelope<T>(
        @JsonProperty("event_id") String eventId,
        @JsonProperty("event_type") String eventType,
        @JsonProperty("event_version") int eventVersion,
        String timestamp,
        String producer,
        T payload,
        @JsonProperty("organization_id") String organizationId) {

    /** Compatibility constructor for the original six-field envelope.
     * @param id source event identifier
     * @param type canonical event type
     * @param version envelope version
     * @param time UTC event time
     * @param producerId service identifier
     * @param body business event payload
     */
    public PlatformEventEnvelope(final String id, final String type, final int version,
                                 final String time, final String producerId, final T body) {
        this(id, type, version, time, producerId, body, null);
    }

    /**
     * Validates the six mandatory fields of the platform envelope.
     *
     * @param eventId      id of the source event
     * @param eventType    canonical event type
     * @param eventVersion version of the envelope schema
     * @param timestamp    UTC emission time
     * @param producer     id of the producing service
     * @param payload      business payload
     * @param organizationId owning organization identifier, when available
     */
    public PlatformEventEnvelope {
        if (eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("eventId no puede ser nulo ni estar en blanco");
        }
        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException("eventType no puede ser nulo ni estar en blanco");
        }
        if (timestamp == null || !UtcTimestamps.isValidUtcInstant(timestamp)) {
            throw new IllegalArgumentException("timestamp debe ser una marca temporal UTC válida terminada en 'Z'");
        }
        if (producer == null || producer.isBlank()) {
            throw new IllegalArgumentException("producer no puede ser nulo ni estar en blanco");
        }
        Objects.requireNonNull(payload, "payload no puede ser nulo");
        if (organizationId != null && !UUID.fromString(organizationId).toString().equals(organizationId)) {
            throw new IllegalArgumentException("organizationId must be a canonical UUID");
        }
    }
}
