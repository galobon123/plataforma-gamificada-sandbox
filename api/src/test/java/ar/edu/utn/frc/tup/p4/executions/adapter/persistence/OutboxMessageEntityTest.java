package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.testbuilder.OutboxMessageEntityTestBuilder;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class OutboxMessageEntityTest {

    @Test
    void startsWithoutPublishedAtAndWithPendingStatus() {
        OutboxMessageEntity entity = OutboxMessageEntityTestBuilder.pending(
                java.util.UUID.randomUUID(), "WorkRequested", "{}");

        assertNull(entity.getPublishedAt());
        assertNotNull(entity.getCreatedAt());
        assertEquals("PENDING", entity.getStatus());
    }

    @Test
    void markPublishedSetsThePublicationInstantAndTransitionsStatusToPublished() {
        OutboxMessageEntity entity = OutboxMessageEntityTestBuilder.pending(
                java.util.UUID.randomUUID(), "WorkRequested", "{}");
        Instant when = Instant.parse("2026-01-01T00:00:00Z");

        entity.markPublished(when);

        assertEquals(when, entity.getPublishedAt());
        assertEquals("PUBLISHED", entity.getStatus());
    }

    @Test
    void markPublishedRejectsNullInstant() {
        OutboxMessageEntity entity = OutboxMessageEntityTestBuilder.pending(
                java.util.UUID.randomUUID(), "WorkRequested", "{}");

        org.junit.jupiter.api.Assertions.assertThrows(
                NullPointerException.class,
                () -> entity.markPublished(null));
    }

    @Test
    void recordTransientFailureSchedulesTheRetryWithoutTouchingAttempts() {
        OutboxMessageEntity entity = OutboxMessageEntityTestBuilder.pending(
                java.util.UUID.randomUUID(), "ExecutionCompleted", "{}");
        Instant retryAt = Instant.parse("2026-01-01T00:00:05Z");

        entity.recordTransientFailure("broker down", retryAt);
        entity.recordTransientFailure("broker still down", retryAt.plusSeconds(10));

        assertEquals(0, entity.getAttempts());
        assertEquals(2, entity.getTransientFailures());
        assertEquals(retryAt.plusSeconds(10), entity.getNextRetryAt());
        assertEquals("broker still down", entity.getLastError());
        assertEquals("PENDING", entity.getStatus());
        assertNull(entity.getQuarantinedAt());
    }

    @Test
    void recordTransientFailureRejectsNullRetryInstant() {
        OutboxMessageEntity entity = OutboxMessageEntityTestBuilder.pending(
                java.util.UUID.randomUUID(), "ExecutionCompleted", "{}");

        org.junit.jupiter.api.Assertions.assertThrows(
                NullPointerException.class,
                () -> entity.recordTransientFailure("broker down", null));
    }

    @Test
    void markPublishedClearsThePendingRetry() {
        OutboxMessageEntity entity = OutboxMessageEntityTestBuilder.pending(
                java.util.UUID.randomUUID(), "ExecutionCompleted", "{}");
        entity.recordTransientFailure("broker down", Instant.parse("2026-01-01T00:00:05Z"));

        entity.markPublished(Instant.parse("2026-01-01T00:00:10Z"));

        assertNull(entity.getNextRetryAt());
    }
}
