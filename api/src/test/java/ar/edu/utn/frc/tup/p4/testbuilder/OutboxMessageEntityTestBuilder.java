package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.TestOrganizationIds;

import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.OutboxMessageEntity;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.UUID;

/**
 * Fluent test builder for {@link OutboxMessageEntity}.
 * Sets up transactional outbox records simulating pending and published states.
 */
public final class OutboxMessageEntityTestBuilder {

    private UUID id = UUID.randomUUID();
    private UUID aggregateId = UUID.randomUUID();
    private String aggregateType = "Execution";
    private String type = "ExecutionCompleted";
    private String payload;
    private String status = "PENDING";
    private UUID organizationId = TestOrganizationIds.ORGANIZATION_ID;
    private String traceparent;
    private String requestId;
    private Instant publishedAt;
    private Instant createdAt = Instant.now();
    private int attempts = 0;
    private String lastError;
    private Instant quarantinedAt;

    private OutboxMessageEntityTestBuilder() {
    }

    public static OutboxMessageEntityTestBuilder anOutboxMessageEntity() {
        return new OutboxMessageEntityTestBuilder();
    }

    public OutboxMessageEntityTestBuilder withId(UUID id) {
        this.id = id;
        return this;
    }

    public OutboxMessageEntityTestBuilder withAggregateId(UUID aggregateId) {
        this.aggregateId = aggregateId;
        return this;
    }

    public OutboxMessageEntityTestBuilder withAggregateType(String aggregateType) {
        this.aggregateType = aggregateType;
        return this;
    }

    public OutboxMessageEntityTestBuilder withType(String type) {
        this.type = type;
        return this;
    }

    public OutboxMessageEntityTestBuilder withOrganizationId(UUID organizationId) {
        this.organizationId = organizationId;
        return this;
    }

    public OutboxMessageEntityTestBuilder withTraceparent(String traceparent) {
        this.traceparent = traceparent;
        return this;
    }

    public OutboxMessageEntityTestBuilder withRequestId(String requestId) {
        this.requestId = requestId;
        return this;
    }

    public OutboxMessageEntityTestBuilder withPayload(String payload) {
        this.payload = payload;
        return this;
    }

    public OutboxMessageEntityTestBuilder withStatus(String status) {
        this.status = status;
        return this;
    }

    public OutboxMessageEntityTestBuilder withPublishedAt(Instant publishedAt) {
        this.publishedAt = publishedAt;
        this.status = "PUBLISHED";
        return this;
    }

    public OutboxMessageEntityTestBuilder withCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
        return this;
    }

    public OutboxMessageEntityTestBuilder withAttempts(int attempts) {
        this.attempts = attempts;
        return this;
    }

    public OutboxMessageEntityTestBuilder withLastError(String lastError) {
        this.lastError = lastError;
        return this;
    }

    public OutboxMessageEntityTestBuilder withQuarantinedAt(Instant quarantinedAt) {
        this.quarantinedAt = quarantinedAt;
        this.status = "QUARANTINED";
        return this;
    }

    /**
     * @param aggregateId the execution that owns the message
     * @param type the message type
     * @param payloadJson the already serialized payload
     * @return a PENDING row with a random id, created now
     */
    public static OutboxMessageEntity pending(UUID aggregateId, String type, String payloadJson) {
        OutboxMessageEntity entity = BeanUtils.instantiateClass(OutboxMessageEntity.class);
        ReflectionTestUtils.setField(entity, "id", UUID.randomUUID());
        ReflectionTestUtils.setField(entity, "aggregateId", aggregateId);
        ReflectionTestUtils.setField(entity, "aggregateType", "Execution");
        ReflectionTestUtils.setField(entity, "type", type);
        ReflectionTestUtils.setField(entity, "organizationId", TestOrganizationIds.ORGANIZATION_ID);
        ReflectionTestUtils.setField(entity, "payload", payloadJson);
        ReflectionTestUtils.setField(entity, "status", OutboxMessageEntity.PENDING_STATUS);
        ReflectionTestUtils.setField(entity, "createdAt", Instant.now());
        ReflectionTestUtils.setField(entity, "attempts", 0);
        return entity;
    }

    public OutboxMessageEntity build() {
        final String body = payload != null ? payload
                : "{\"execution_id\":\"" + aggregateId + "\",\"status\":\"COMPLETED\"}";
        OutboxMessageEntity entity = pending(aggregateId, type, body);
        ReflectionTestUtils.setField(entity, "id", id);
        ReflectionTestUtils.setField(entity, "aggregateType", aggregateType);
        ReflectionTestUtils.setField(entity, "status", status);
        ReflectionTestUtils.setField(entity, "organizationId", organizationId);
        ReflectionTestUtils.setField(entity, "traceparent", traceparent);
        ReflectionTestUtils.setField(entity, "requestId", requestId);
        ReflectionTestUtils.setField(entity, "publishedAt", publishedAt);
        ReflectionTestUtils.setField(entity, "createdAt", createdAt);
        ReflectionTestUtils.setField(entity, "attempts", attempts);
        ReflectionTestUtils.setField(entity, "lastError", lastError);
        ReflectionTestUtils.setField(entity, "quarantinedAt", quarantinedAt);
        return entity;
    }
}
