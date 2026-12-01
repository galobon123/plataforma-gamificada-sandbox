package ar.edu.utn.frc.tup.p4.testbuilder;

import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.OutboxMessageEntity;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OutboxMessageEntityTestBuilderTest {

    @Test
    @DisplayName("Default outbox builder produces a valid pending message")
    void defaultOutboxMessageIsPending() {
        OutboxMessageEntity entity = TestBuilders.anOutboxMessageEntity().build();

        assertThat(entity.getId()).isNotNull();
        assertThat(entity.getAggregateId()).isNotNull();
        assertThat(entity.getAggregateType()).isEqualTo("Execution");
        assertThat(entity.getType()).isEqualTo("ExecutionCompleted");
        assertThat(entity.getStatus()).isEqualTo("PENDING");
        assertThat(entity.getPayload()).contains("COMPLETED");
        assertThat(entity.getPublishedAt()).isNull();
        assertThat(entity.getCreatedAt()).isNotNull();
    }

    @Test
    @DisplayName("Default payload references the aggregate id set through withAggregateId")
    void defaultPayloadFollowsAggregateId() {
        UUID aggregateId = UUID.randomUUID();

        OutboxMessageEntity entity = TestBuilders.anOutboxMessageEntity()
                .withAggregateId(aggregateId)
                .build();

        assertThat(entity.getAggregateId()).isEqualTo(aggregateId);
        assertThat(entity.getPayload()).contains("\"execution_id\":\"" + aggregateId + "\"");
    }

    @Test
    @DisplayName("Published outbox builder correctly populates published timestamp and status")
    void publishedOutboxMessageHasTimestamp() {
        UUID customId = UUID.randomUUID();
        UUID customAggregateId = UUID.randomUUID();
        Instant publishedInstant = Instant.parse("2026-10-13T20:00:00Z");

        OutboxMessageEntity entity = TestBuilders.anOutboxMessageEntity()
                .withId(customId)
                .withAggregateId(customAggregateId)
                .withType("ExecutionFailed")
                .withPayload("{\"reason\":\"TIMEOUT\"}")
                .withPublishedAt(publishedInstant)
                .build();

        assertThat(entity.getId()).isEqualTo(customId);
        assertThat(entity.getAggregateId()).isEqualTo(customAggregateId);
        assertThat(entity.getType()).isEqualTo("ExecutionFailed");
        assertThat(entity.getStatus()).isEqualTo("PUBLISHED");
        assertThat(entity.getPublishedAt()).isEqualTo(publishedInstant);
        assertThat(entity.getPayload()).contains("TIMEOUT");
    }
}
