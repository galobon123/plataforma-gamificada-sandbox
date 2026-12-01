package ar.edu.utn.frc.tup.p4.messaging.events;

/**
 * Constants and topology definitions of the platform event bus
 * (Kafka), managed by the Notifications group (HU-10 / T-10-01,
 * superseded by the platform envelope of issue #122).
 *
 * <p>Since issue #122, the Kafka message of {@code ExecutionCompleted} uses
 * the six-field platform envelope (SkillHub {@code contratos-kafka}
 * v3, see {@link PlatformEventEnvelope}) instead of CloudEvents 1.0. The
 * constantes {@code EVENT_TYPE_V1}, {@code SPEC_VERSION}, {@code SCHEMA_URI_V1},
 * {@code SOURCE} and {@code CONTENT_TYPE_JSON} remain valid only for the
 * internal format of the outbox row ({@link ExecutionCompletedEvent}), which
 * did not change.
 */
@SuppressWarnings("PMD.CommentSize")
public final class PlatformEventsTopology {

    /**
     * Default name of the Kafka topic for run-completed events.
     * Configurable through
     * {@code app.kafka.topics.execution-completed}. Since issue #122 it is the
     * shared platform topic {@code sandbox.events}.
     */
    public static final String DEFAULT_TOPIC = "sandbox.events";

    /**
     * Platform event type emitted in the six-field envelope
     * (issue #122).
     */
    public static final String PLATFORM_EVENT_TYPE = "EXECUTION_COMPLETED";

    /**
     * Version of the platform envelope emitted for {@code ExecutionCompleted}.
     */
    public static final int PLATFORM_EVENT_VERSION = 1;

    /**
     * Default producer id of the platform envelope.
     * Configurable through {@code app.kafka.producer-id}.
     */
    public static final String DEFAULT_PRODUCER_ID = "tema-06-sandbox-service";

    /**
     * Canonical, versioned name of the emitted event type (CloudEvents type).
     * Valid only for the internal format of the outbox row.
     */
    public static final String EVENT_TYPE_V1 = "ar.edu.utn.frc.tup.p4.sandbox.execution.completed.v1";

    /**
     * Version of the CloudEvents specification used on the platform.
     * Valid only for the internal format of the outbox row.
     */
    public static final String SPEC_VERSION = "1.0";

    /**
     * Canonical URI of the JSON schema of the v1 event.
     * Valid only for the internal format of the outbox row.
     */
    public static final String SCHEMA_URI_V1 =
            "https://schemas.plataforma-gamificada.frc.utn.edu.ar/sandbox/execution-completed.v1.json";

    /**
     * Identifier of the producer of the event (URI).
     * Valid only for the internal format of the outbox row.
     */
    public static final String SOURCE = "/services/ms-sandbox";

    /**
     * MIME type of the event payload.
     * Valid only for the internal format of the outbox row.
     */
    public static final String CONTENT_TYPE_JSON = "application/json";

    /**
     * Private constructor that prevents instantiating this utility class.
     */
    private PlatformEventsTopology() {
    }
}
