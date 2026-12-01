package ar.edu.utn.frc.tup.p4.messaging.events;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.UUID;

/**
 * CloudEvents 1.0 event for ExecutionCompleted (HU-10 / T-10-01).
 *
 * @param specversion     CloudEvents specification version
 * @param id              unique id of the emitted event (canonical UUID)
 * @param source          producer of the event
 * @param type            canonical name of the event type
 * @param time            UTC emission time in RFC 3339 format
 * @param datacontenttype content type of the payload
 * @param dataschema      optional URI that references the canonical schema
 * @param traceparent     W3C context identifier
 * @param data            payload of the event
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
@SuppressWarnings("PMD.CommentSize")
public record ExecutionCompletedEvent(
        String specversion,
        String id,
        String source,
        String type,
        String time,
        String datacontenttype,
        String dataschema,
        String traceparent,
        ExecutionCompletedData data
) {

    /**
     * Validates the metadata required by CloudEvents 1.0.
     *
     * @param specversion     specification version
     * @param id              unique event id
     * @param source          producer of the event
     * @param type            canonical name of the event type
     * @param time            UTC emission time
     * @param datacontenttype content type of the payload
     * @param dataschema      optional schema URI
     * @param traceparent     W3C context identifier
     * @param data            payload of the event
     */
    public ExecutionCompletedEvent {
        if (specversion == null || specversion.isBlank()) {
            throw new IllegalArgumentException("specversion no puede ser nulo ni estar en blanco");
        }
        if (id == null || !isCanonicalUuid(id)) {
            throw new IllegalArgumentException("id debe ser un UUID canónico no nulo");
        }
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("source no puede ser nulo ni estar en blanco");
        }
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("type no puede ser nulo ni estar en blanco");
        }
        if (time == null || !UtcTimestamps.isValidUtcInstant(time)) {
            throw new IllegalArgumentException("time debe ser una marca temporal UTC válida terminada en 'Z'");
        }
        if (datacontenttype == null || datacontenttype.isBlank()) {
            throw new IllegalArgumentException("datacontenttype no puede ser nulo ni estar en blanco");
        }
        if (data == null) {
            throw new IllegalArgumentException("data no puede ser nulo");
        }
    }

    /**
     * Creates a canonical event for the given payload.
     *
     * @param data payload of the run
     * @return the CloudEvents event
     */
    public static ExecutionCompletedEvent create(final ExecutionCompletedData data) {
        return create(data, null, null);
    }

    /**
     * Creates a canonical event with tracing context.
     *
     * @param data payload of the run
     * @param traceparent W3C traceparent header
     * @return the CloudEvents event
     */
    public static ExecutionCompletedEvent create(final ExecutionCompletedData data, final String traceparent) {
        return create(data, traceparent, null);
    }

    /**
     * Creates a canonical event with tracing context and a schema reference.
     *
     * @param data payload of the run
     * @param traceparent W3C traceparent header
     * @param dataschema optional URI of the payload schema
     * @return the CloudEvents event
     */
    public static ExecutionCompletedEvent create(
            final ExecutionCompletedData data,
            final String traceparent,
            final String dataschema) {
        return new ExecutionCompletedEvent(
                PlatformEventsTopology.SPEC_VERSION,
                UUID.randomUUID().toString(),
                PlatformEventsTopology.SOURCE,
                PlatformEventsTopology.EVENT_TYPE_V1,
                Instant.now().toString(),
                PlatformEventsTopology.CONTENT_TYPE_JSON,
                dataschema,
                traceparent,
                data
        );
    }

    /**
     * Checks whether a string matches the canonical representation of a UUID.
     *
     * @param candidate string to check
     * @return {@code true} if it is a UUID in lowercase canonical format
     */
    private static boolean isCanonicalUuid(final String candidate) {
        try {
            final UUID uuid = UUID.fromString(candidate);
            return uuid.toString().equals(candidate);
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
