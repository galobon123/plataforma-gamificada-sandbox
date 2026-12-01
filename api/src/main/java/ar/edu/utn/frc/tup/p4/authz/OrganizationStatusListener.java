package ar.edu.utn.frc.tup.p4.authz;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Maintains the durable organization lifecycle projection from Users events. */
@Component
@ConditionalOnProperty(name = "app.multi-org.events.enabled", havingValue = "true")
public class OrganizationStatusListener {
    /** Logger for rejected upstream lifecycle events. */
    private static final Logger LOGGER = LoggerFactory.getLogger(OrganizationStatusListener.class);
    /** Producer identifier authorized to update this projection. */
    private static final String USERS_PRODUCER = "tema-01-users-service";
    /** Supported event names mapped to their resulting organization state. */
    private static final Map<String, String> STATUS_BY_EVENT = Map.of(
            "ORGANIZATION_CREATED", "ACTIVE",
            "ORGANIZATION_SUSPENDED", "SUSPENDED",
            "ORGANIZATION_REACTIVATED", "ACTIVE");

    /** JSON parser for the Users event envelope. */
    private final ObjectMapper objectMapper;
    /** Durable organization state projection. */
    private final OrganizationStatusRepository organizations;

    /** Creates the listener with event deserialization and persistence adapters.
     * @param mapper JSON event parser
     * @param repository durable organization projection
     */
    public OrganizationStatusListener(final ObjectMapper mapper, final OrganizationStatusRepository repository) {
        objectMapper = mapper;
        organizations = repository;
    }

    /** Applies a supported organization lifecycle event. The consumer group is stable per deployment, so
     * every replica shares one offset, and a new group replays the topic from the start (the upsert is idempotent).
     * @param message serialized Users organization lifecycle event
     */
    @KafkaListener(topics = "${app.multi-org.events.topic:users.events}",
            groupId = "${app.multi-org.events.group-id}",
            containerFactory = OrganizationStatusKafkaConfiguration.CONTAINER_FACTORY,
            properties = "auto.offset.reset=earliest")
    public void onMessage(final String message) {
        try {
            JsonNode envelope = objectMapper.readTree(message);
            String eventType = envelope.path("event_type").asText();
            String status = STATUS_BY_EVENT.get(eventType);
            if (status == null) {
                return;
            }
            if (envelope.path("event_version").asInt(-1) != 1
                    || !USERS_PRODUCER.equals(envelope.path("producer").asText())) {
                LOGGER.warn("Ignoring organization event with unsupported producer or version");
                return;
            }
            JsonNode payload = envelope.path("payload");
            String envelopeOrganization = envelope.path("organization_id").asText(null);
            String payloadOrganization = payload.path("organization_id").asText(null);
            if ((envelopeOrganization == null || envelopeOrganization.isBlank())
                    && (payloadOrganization == null || payloadOrganization.isBlank())) {
                throw new IllegalStateException("Organization lifecycle event has no organization_id");
            }
            if (envelopeOrganization != null && !envelopeOrganization.isBlank()
                    && payloadOrganization != null && !payloadOrganization.isBlank()
                    && !Objects.equals(envelopeOrganization, payloadOrganization)) {
                throw new IllegalStateException("Organization lifecycle event has conflicting organization_id values");
            }
            String organizationValue = envelopeOrganization == null || envelopeOrganization.isBlank()
                    ? payloadOrganization : envelopeOrganization;
            UUID organizationId;
            try {
                organizationId = UUID.fromString(organizationValue);
            } catch (IllegalArgumentException exception) {
                throw new IllegalStateException("Organization lifecycle event has an invalid organization_id",
                        exception);
            }
            if (!status.equals(payload.path("status").asText())) {
                LOGGER.warn("Ignoring organization event with inconsistent status for {}", organizationId);
                return;
            }
            organizations.upsert(organizationId, status);
        } catch (JsonProcessingException exception) {
            // Invalid JSON cannot be applied; organization validation failures propagate so Kafka retries and
            // dead-letters the event rather than assigning it to another organization.
            LOGGER.warn("Ignoring malformed organization lifecycle event ({})",
                    exception.getClass().getSimpleName());
        }
    }
}
