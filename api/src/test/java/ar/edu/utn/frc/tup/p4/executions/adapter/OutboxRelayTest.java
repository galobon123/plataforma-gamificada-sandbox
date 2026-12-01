package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.executions.adapter.metrics.OutboxRelayMetrics;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.OutboxMessageEntity;
import ar.edu.utn.frc.tup.p4.testbuilder.OutboxMessageEntityTestBuilder;
import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.SpringDataOutboxRepository;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionCompletedEventPublisher;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedData;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedEvent;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static ar.edu.utn.frc.tup.p4.executions.domain.PublishOutcome.BROKER_UNAVAILABLE;
import static ar.edu.utn.frc.tup.p4.executions.domain.PublishOutcome.CONFIRMED;
import static ar.edu.utn.frc.tup.p4.executions.domain.PublishOutcome.REJECTED;

class OutboxRelayTest {

    private static final String PRODUCER_ID = "tema-06-sandbox-service";

    /** A commit SHA of the student code (HU-1.1 format: 40 lowercase hex). */
    private static final String SHA = "3f9a1c2e4b5d6f708192a3b4c5d6e7f809102132";

    /** Quoted camelCase keys that must never appear in the published Kafka message (issue 273, issue 396). */
    private static final String[] CAMEL_CASE_KEYS = {
        "\"eventId\"", "\"eventType\"", "\"eventVersion\"", "\"executionId\"", "\"idempotencyKey\"",
        "\"studentId\"", "\"courseId\"", "\"profileId\"", "\"finishedAt\"", "\"attemptId\"",
        "\"runnerImageDigest\"", "\"executorKind\"", "\"organizationId\""};

    /** Simula y registra los límites de cada transacción abierta vía TransactionTemplate (issue #250). */
    private static final class RecordingTransactionManager extends AbstractPlatformTransactionManager {

        private final List<String> events;

        RecordingTransactionManager() {
            this(new ArrayList<>());
        }

        RecordingTransactionManager(final List<String> events) {
            this.events = events;
        }

        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(final Object transaction, final TransactionDefinition definition) {
            events.add("begin");
        }

        @Override
        protected void doCommit(final DefaultTransactionStatus status) {
            events.add("commit");
        }

        @Override
        protected void doRollback(final DefaultTransactionStatus status) {
            events.add("rollback");
        }
    }

    private final SpringDataOutboxRepository repository = mock(SpringDataOutboxRepository.class);
    private final ExecutionCompletedEventPublisher executionCompletedPublisher =
            mock(ExecutionCompletedEventPublisher.class);
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final RecordingTransactionManager transactionManager = new RecordingTransactionManager();
    private final OutboxRelay relay = new OutboxRelay(
            repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 100, 5);

    @Test
    void skipsUnknownMessageTypesWithoutCrashing() {
        OutboxMessageEntity unknown = OutboxMessageEntityTestBuilder.pending(
                UUID.randomUUID(), "UnknownEvent", "{}");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(unknown));

        relay.relayPendingMessages();

        assertNull(unknown.getPublishedAt());
        verify(executionCompletedPublisher, never()).publishAndConfirm(any(), any(), any(), any(), any());
        verify(repository, never()).save(any());
        verify(repository, never()).markPublished(any(), any());
    }

    /**
     * Rows left by the retired RabbitMQ queue: the repository does not return them (see
     * {@code SpringDataOutboxRepositoryIntegrationTest}); if one reached the relay anyway it must
     * be neither published nor marked, must not throw and must not block the rest of the batch.
     */
    @Test
    void doesNotPublishNorMarkAHistoricalWorkRequestedRowAndKeepsRelayingTheRest() throws Exception {
        OutboxMessageEntity historical = OutboxMessageEntityTestBuilder.pending(
                UUID.randomUUID(), "WorkRequested", "{\"executionId\":\"old-1\",\"profileId\":\"java21-junit\"}");
        String executionId = UUID.randomUUID().toString();
        OutboxMessageEntity completed = executionCompletedRow(executionId, "COMPLETED");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(historical, completed));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        relay.relayPendingMessages();

        assertNull(historical.getPublishedAt());
        assertThat(historical.getStatus()).isEqualTo("PENDING");
        verify(repository, never()).save(any());
        verify(repository, never()).markPublished(eq(historical.getId()), any());
        verify(repository).markPublished(eq(completed.getId()), any(Instant.class));
        verify(executionCompletedPublisher, times(1)).publishAndConfirm(any(), any(), any(), any(), any());
    }

    @Test
    void stampsPublishedAtWithTheInjectedClock() throws Exception {
        Instant now = Instant.parse("2026-10-19T12:00:00Z");
        OutboxRelay fixedClockRelay = new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 100, 5);
        fixedClockRelay.setClock(Clock.fixed(now, ZoneOffset.UTC));
        String executionId = UUID.randomUUID().toString();
        ExecutionCompletedEvent event = ExecutionCompletedEvent.create(new ExecutionCompletedData(
                executionId, "idem-1", "student-1", "course-1", "COMPLETED"));
        OutboxMessageEntity pending = OutboxMessageEntityTestBuilder.pending(
                UUID.fromString(executionId), "ExecutionCompleted", objectMapper.writeValueAsString(event));
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(pending));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        fixedClockRelay.relayPendingMessages();

        verify(repository).markPublished(pending.getId(), now);
        verify(repository, never()).save(any());
    }

    @Test
    void publishesExecutionCompletedToKafkaAndMarksItAfterConfirmation() throws Exception {
        String executionId = UUID.randomUUID().toString();
        ExecutionCompletedEvent event = ExecutionCompletedEvent.create(new ExecutionCompletedData(
                executionId, "idem-1", "student-1", "course-1", "COMPLETED"));
        String payload = objectMapper.writeValueAsString(event);
        OutboxMessageEntity pending = OutboxMessageEntityTestBuilder.pending(
                UUID.fromString(executionId), "ExecutionCompleted", payload);
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(pending));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        relay.relayPendingMessages();

        ArgumentCaptor<String> envelopeCaptor = ArgumentCaptor.forClass(String.class);
        verify(executionCompletedPublisher).publishAndConfirm(eq(executionId), envelopeCaptor.capture(), any(), any(), any());
        JsonNode envelope = objectMapper.readTree(envelopeCaptor.getValue());
        assertThat(fieldNames(envelope)).isEqualTo(Set.of(
                "event_id", "event_type", "event_version", "timestamp", "producer", "payload", "organization_id"));
        assertThat(envelope.get("event_id").asText()).isEqualTo(event.id());
        assertThat(envelope.get("event_type").asText()).isEqualTo("EXECUTION_COMPLETED");
        assertThat(envelope.get("event_version").asInt()).isEqualTo(1);
        assertThat(envelope.get("timestamp").asText()).isEqualTo(event.time());
        assertThat(envelope.get("producer").asText()).isEqualTo(PRODUCER_ID);
        assertThat(envelope.get("payload").get("execution_id").asText()).isEqualTo(executionId);
        assertThat(envelope.get("payload").get("idempotency_key").asText()).isEqualTo("idem-1");
        assertThat(envelope.get("payload").get("student_id").asText()).isEqualTo("student-1");
        assertThat(envelope.get("payload").get("course_id").asText()).isEqualTo("course-1");
        assertThat(envelope.get("payload").has("profile_id")).isFalse();
        assertThat(envelope.get("payload").has("finished_at")).isFalse();
        assertThat(envelopeCaptor.getValue()).doesNotContain(CAMEL_CASE_KEYS);
        verify(repository).markPublished(eq(pending.getId()), any(Instant.class));
        verify(repository, never()).save(any());
    }

    /** Issue #568: markPublished uses an atomic UPDATE by id instead of saving the detached entity. */
    @Test
    void doesNotSaveDetachedEntityWhenMarkingPublished() {
        Instant now = Instant.parse("2026-10-22T15:00:00Z");
        relay.setClock(Clock.fixed(now, ZoneOffset.UTC));
        String executionId = UUID.randomUUID().toString();
        OutboxMessageEntity detachedRow = executionCompletedRow(executionId, "COMPLETED");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(detachedRow));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);
        when(repository.markPublished(detachedRow.getId(), now)).thenReturn(0);

        relay.relayPendingMessages();

        verify(repository).markPublished(detachedRow.getId(), now);
        verify(repository, never()).save(any());
        assertThat(detachedRow.getStatus()).isEqualTo("PENDING");
        assertNull(detachedRow.getPublishedAt());
    }

    @Test
    void relaysDurableOrganizationAndCorrelationContextToPublisher() throws Exception {
        String executionId = UUID.randomUUID().toString();
        UUID organizationId = UUID.fromString("11111111-1111-4111-8111-111111111111");
        String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
        String requestId = "request-123";
        ExecutionCompletedEvent event = ExecutionCompletedEvent.create(new ExecutionCompletedData(
                executionId, "idem-context", "student-1", "course-1", "COMPLETED"));
        OutboxMessageEntity pending = OutboxMessageEntityTestBuilder.anOutboxMessageEntity()
                .withAggregateId(UUID.fromString(executionId))
                .withType("ExecutionCompleted")
                .withPayload(objectMapper.writeValueAsString(event))
                .withOrganizationId(organizationId)
                .withTraceparent(traceparent)
                .withRequestId(requestId)
                .build();
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(pending));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), eq(organizationId.toString()),
                eq(traceparent), eq(requestId))).thenReturn(CONFIRMED);

        relay.relayPendingMessages();

        ArgumentCaptor<String> organizationCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> traceparentCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> requestIdCaptor = ArgumentCaptor.forClass(String.class);
        verify(executionCompletedPublisher).publishAndConfirm(eq(executionId), any(), organizationCaptor.capture(),
                traceparentCaptor.capture(), requestIdCaptor.capture());
        assertThat(organizationCaptor.getValue()).isEqualTo(organizationId.toString());
        assertThat(traceparentCaptor.getValue()).isEqualTo(traceparent);
        assertThat(requestIdCaptor.getValue()).isEqualTo(requestId);
        verify(repository).markPublished(eq(pending.getId()), any(Instant.class));
        verify(repository, never()).save(any());
    }


    /** Issue 273: a row stored in the old camelCase CloudEvents format still relays, now as snake_case. */
    @Test
    void relaysAnOutboxRowStoredInTheOldCamelCaseFormatAsSnakeCase() throws Exception {
        String executionId = UUID.randomUUID().toString();
        String eventId = UUID.randomUUID().toString();
        String storedCamelCase = "{\"specversion\":\"1.0\",\"id\":\"" + eventId + "\","
                + "\"source\":\"/sandbox\",\"type\":\"ExecutionCompleted\","
                + "\"time\":\"2026-10-08T18:00:01Z\",\"datacontenttype\":\"application/json\","
                + "\"data\":{\"executionId\":\"" + executionId + "\",\"idempotencyKey\":\"idem-old\","
                + "\"studentId\":\"student-1\",\"courseId\":\"course-1\",\"status\":\"COMPLETED\","
                + "\"profileId\":\"java21-junit\",\"finishedAt\":\"2026-10-08T18:00:00Z\"}}";
        OutboxMessageEntity pending = OutboxMessageEntityTestBuilder.pending(
                UUID.fromString(executionId), "ExecutionCompleted", storedCamelCase);
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(pending));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        relay.relayPendingMessages();

        ArgumentCaptor<String> envelopeCaptor = ArgumentCaptor.forClass(String.class);
        verify(executionCompletedPublisher).publishAndConfirm(eq(executionId), envelopeCaptor.capture(), any(), any(), any());
        assertThat(envelopeCaptor.getValue()).doesNotContain(CAMEL_CASE_KEYS);
        JsonNode envelope = objectMapper.readTree(envelopeCaptor.getValue());
        assertThat(envelope.get("event_id").asText()).isEqualTo(eventId);
        assertThat(envelope.get("timestamp").asText()).isEqualTo("2026-10-08T18:00:01Z");
        assertThat(envelope.get("payload").get("execution_id").asText()).isEqualTo(executionId);
        assertThat(envelope.get("payload").get("idempotency_key").asText()).isEqualTo("idem-old");
        assertThat(envelope.get("payload").get("profile_id").asText()).isEqualTo("java21-junit");
        assertThat(envelope.get("payload").get("finished_at").asText()).isEqualTo("2026-10-08T18:00:00Z");
        verify(repository).markPublished(eq(pending.getId()), any(Instant.class));
    }

    @Test
    void keepsExecutionCompletedPendingWhenKafkaDoesNotConfirm() throws Exception {
        String executionId = UUID.randomUUID().toString();
        ExecutionCompletedEvent event = ExecutionCompletedEvent.create(new ExecutionCompletedData(
                executionId, "idem-2", "student-2", "course-1", "TIMEOUT"));
        String payload = objectMapper.writeValueAsString(event);
        OutboxMessageEntity pending = OutboxMessageEntityTestBuilder.pending(
                UUID.fromString(executionId), "ExecutionCompleted", payload);
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(pending));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any()))
                .thenReturn(BROKER_UNAVAILABLE);
        when(repository.findById(pending.getId())).thenReturn(Optional.of(pending));

        relay.relayPendingMessages();

        assertNull(pending.getPublishedAt());
        assertThat(pending.getStatus()).isEqualTo("PENDING");
        assertThat(pending.getAttempts()).isZero();
        assertThat(pending.getTransientFailures()).isEqualTo(1);
    }

    @Test
    void keepsTheSameEventIdAcrossRetriesOfTheSamePendingRow() throws Exception {
        String executionId = UUID.randomUUID().toString();
        ExecutionCompletedEvent event = ExecutionCompletedEvent.create(new ExecutionCompletedData(
                executionId, "idem-retry", "student-1", "course-1", "COMPLETED"));
        String payload = objectMapper.writeValueAsString(event);
        OutboxMessageEntity pending = OutboxMessageEntityTestBuilder.pending(
                UUID.fromString(executionId), "ExecutionCompleted", payload);
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(pending));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any()))
                .thenReturn(BROKER_UNAVAILABLE, CONFIRMED);

        relay.relayPendingMessages();
        relay.relayPendingMessages();

        ArgumentCaptor<String> envelopeCaptor = ArgumentCaptor.forClass(String.class);
        verify(executionCompletedPublisher, times(2))
                .publishAndConfirm(eq(executionId), envelopeCaptor.capture(), any(), any(), any());
        List<String> eventIds = envelopeCaptor.getAllValues().stream()
                .map(this::readEventId)
                .toList();
        assertThat(eventIds).containsExactly(event.id(), event.id());
    }

    /** HU-7.1-T3: the repo + sha fields reach Kafka through the same relay, keyed by executionId. */
    @Test
    void publishesTheExtendedEventWithItsGradingFieldsKeyedByExecutionId() throws Exception {
        String executionId = UUID.randomUUID().toString();
        ExecutionCompletedEvent event = ExecutionCompletedEvent.create(new ExecutionCompletedData(
                executionId, "idem-ext", "student-1", "course-1", "COMPLETED", "java21-junit",
                "2026-10-08T18:00:00Z", "attempt-7", SHA,
                new ExecutionCompletedData.Score(new BigDecimal("87.50"), new BigDecimal("100"))));
        OutboxMessageEntity pending = executionCompletedRow(event);
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(pending));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        relay.relayPendingMessages();

        ArgumentCaptor<String> envelopeCaptor = ArgumentCaptor.forClass(String.class);
        verify(executionCompletedPublisher).publishAndConfirm(eq(executionId), envelopeCaptor.capture(), any(), any(), any());
        JsonNode payload = objectMapper.readTree(envelopeCaptor.getValue()).get("payload");
        assertThat(payload.get("attempt_id").asText()).isEqualTo("attempt-7");
        assertThat(payload.get("sha").asText()).isEqualTo(SHA);
        assertThat(fieldNames(payload.get("score"))).containsExactlyInAnyOrder("earned", "max");
        // The relay reads the row and writes it again: the score must keep its two decimals, not become 87.5.
        assertThat(envelopeCaptor.getValue()).contains("\"score\":{\"earned\":87.50,\"max\":100}");
        assertThat(envelopeCaptor.getValue()).doesNotContain(CAMEL_CASE_KEYS);
        verify(repository).markPublished(eq(pending.getId()), any(Instant.class));
    }

    /** Issue #396: runner image digest and executor kind reach Kafka in snake_case. */
    @Test
    void publishesRunnerImageDigestAndExecutorKindInSnakeCase() throws Exception {
        final String executionId = UUID.randomUUID().toString();
        final String digest = "ghcr.io/test/runner@sha256:" + "a".repeat(64);
        final ExecutionCompletedEvent event = ExecutionCompletedEvent.create(new ExecutionCompletedData(
                executionId, "idem-runner", "student-1", "course-1", "COMPLETED", "java21-junit",
                "2026-10-08T18:00:00Z", "attempt-7", SHA,
                new ExecutionCompletedData.Score(new BigDecimal("87.50"), new BigDecimal("100")),
                digest, "GITHUB_ACTIONS"));
        final OutboxMessageEntity pending = executionCompletedRow(event);
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(pending));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        relay.relayPendingMessages();

        final ArgumentCaptor<String> envelopeCaptor = ArgumentCaptor.forClass(String.class);
        verify(executionCompletedPublisher).publishAndConfirm(eq(executionId), envelopeCaptor.capture(), any(), any(), any());
        final JsonNode payload = objectMapper.readTree(envelopeCaptor.getValue()).get("payload");
        assertThat(payload.get("runner_image_digest").asText()).isEqualTo(digest);
        assertThat(payload.get("executor_kind").asText()).isEqualTo("GITHUB_ACTIONS");
        assertThat(envelopeCaptor.getValue()).doesNotContain(CAMEL_CASE_KEYS);
        verify(repository).markPublished(eq(pending.getId()), any(Instant.class));
    }

    /** An infrastructure failure on the new path has attemptId and sha but no score: it is never a zero. */
    @Test
    void publishesTheExtendedEventWithoutScoreWhenThereIsNoGrade() throws Exception {
        String executionId = UUID.randomUUID().toString();
        ExecutionCompletedEvent event = ExecutionCompletedEvent.create(new ExecutionCompletedData(
                executionId, "idem-infra", "student-1", "course-1", "INTERNAL_ERROR", "java21-junit",
                "2026-10-08T18:00:00Z", "attempt-7", SHA, null));
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(executionCompletedRow(event)));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        relay.relayPendingMessages();

        ArgumentCaptor<String> envelopeCaptor = ArgumentCaptor.forClass(String.class);
        verify(executionCompletedPublisher).publishAndConfirm(eq(executionId), envelopeCaptor.capture(), any(), any(), any());
        JsonNode payload = objectMapper.readTree(envelopeCaptor.getValue()).get("payload");
        assertThat(fieldNames(payload)).contains("attempt_id", "sha").doesNotContain("score");
    }

    /** A payload without the grading fields (a historical row) goes through the relay unchanged. */
    @Test
    void keepsTheLegacyPayloadIdenticalThroughTheRelay() throws Exception {
        String executionId = UUID.randomUUID().toString();
        ExecutionCompletedData data = new ExecutionCompletedData(
                executionId, "idem-legacy", "student-1", "course-1", "COMPLETED", "java21-junit",
                "2026-10-08T18:00:00Z");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class)))
                .thenReturn(List.of(executionCompletedRow(ExecutionCompletedEvent.create(data))));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        relay.relayPendingMessages();

        ArgumentCaptor<String> envelopeCaptor = ArgumentCaptor.forClass(String.class);
        verify(executionCompletedPublisher).publishAndConfirm(eq(executionId), envelopeCaptor.capture(), any(), any(), any());
        JsonNode payload = objectMapper.readTree(envelopeCaptor.getValue()).get("payload");
        assertThat(fieldNames(payload)).containsExactlyInAnyOrder(
                "execution_id", "idempotency_key", "student_id", "course_id", "organization_id", "status", "profile_id", "finished_at");
        assertThat(payload.get("finished_at").asText()).isEqualTo(data.finishedAt());
    }

    private OutboxMessageEntity executionCompletedRow(ExecutionCompletedEvent event) throws Exception {
        return OutboxMessageEntityTestBuilder.pending(
                UUID.fromString(event.data().executionId()), "ExecutionCompleted",
                objectMapper.writeValueAsString(event));
    }

    private String readEventId(String envelopeJson) {
        try {
            return objectMapper.readTree(envelopeJson).get("event_id").asText();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private Set<String> fieldNames(JsonNode node) {
        Set<String> names = new HashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    @Test
    void processesEveryPendingRowInTheBatch() {
        String firstId = UUID.randomUUID().toString();
        String secondId = UUID.randomUUID().toString();
        OutboxMessageEntity first = executionCompletedRow(firstId, "COMPLETED");
        OutboxMessageEntity second = executionCompletedRow(secondId, "TIMEOUT");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(first, second));
        when(executionCompletedPublisher.publishAndConfirm(any(), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        relay.relayPendingMessages();

        verify(repository).markPublished(eq(first.getId()), any(Instant.class));
        verify(repository).markPublished(eq(second.getId()), any(Instant.class));
        verify(repository, never()).save(any());
    }

    @Test
    void brokerUnavailableStopsTheBatchAndLeavesTheRestPending() {
        String failedId = UUID.randomUUID().toString();
        String okId = UUID.randomUUID().toString();
        OutboxMessageEntity failedRow = executionCompletedRow(failedId, "COMPLETED");
        OutboxMessageEntity okRow = executionCompletedRow(okId, "TIMEOUT");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(failedRow, okRow));
        when(executionCompletedPublisher.publishAndConfirm(eq(failedId), any(), any(), any(), any()))
                .thenReturn(BROKER_UNAVAILABLE);
        when(executionCompletedPublisher.publishAndConfirm(eq(okId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);
        when(repository.findById(failedRow.getId())).thenReturn(Optional.of(failedRow));

        relay.relayPendingMessages();

        assertNull(failedRow.getPublishedAt());
        assertThat(failedRow.getStatus()).isEqualTo("PENDING");
        assertThat(failedRow.getTransientFailures()).isEqualTo(1);
        assertNull(okRow.getPublishedAt());
        verify(repository, never()).markPublished(eq(failedRow.getId()), any());
        verify(executionCompletedPublisher, never()).publishAndConfirm(eq(okId), any(), any(), any(), any());
        verify(repository, never()).markPublished(any(), any());
    }

    @Test
    void aRowKafkaRejectsBacksOffWithoutBlockingTheNextRow() {
        String rejectedId = UUID.randomUUID().toString();
        String nextId = UUID.randomUUID().toString();
        OutboxMessageEntity rejectedRow = executionCompletedRow(rejectedId, "COMPLETED");
        OutboxMessageEntity nextRow = executionCompletedRow(nextId, "TIMEOUT");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class)))
                .thenReturn(List.of(rejectedRow, nextRow));
        when(executionCompletedPublisher.publishAndConfirm(eq(rejectedId), any(), any(), any(), any()))
                .thenReturn(REJECTED);
        when(executionCompletedPublisher.publishAndConfirm(eq(nextId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);
        when(repository.findById(rejectedRow.getId())).thenReturn(Optional.of(rejectedRow));

        relay.relayPendingMessages();

        assertNull(rejectedRow.getPublishedAt());
        assertThat(rejectedRow.getStatus()).isEqualTo("PENDING");
        assertThat(rejectedRow.getAttempts()).isZero();
        assertThat(rejectedRow.getTransientFailures()).isEqualTo(1);
        verify(repository).markPublished(eq(nextRow.getId()), any(Instant.class));
    }

    @Test
    void rowsConfirmedBeforeTheBrokerFailureStayPublished() {
        String okId = UUID.randomUUID().toString();
        String failedId = UUID.randomUUID().toString();
        OutboxMessageEntity okRow = executionCompletedRow(okId, "COMPLETED");
        OutboxMessageEntity failedRow = executionCompletedRow(failedId, "TIMEOUT");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(okRow, failedRow));
        when(executionCompletedPublisher.publishAndConfirm(eq(okId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);
        when(executionCompletedPublisher.publishAndConfirm(eq(failedId), any(), any(), any(), any()))
                .thenReturn(BROKER_UNAVAILABLE);
        when(repository.findById(failedRow.getId())).thenReturn(Optional.of(failedRow));

        relay.relayPendingMessages();

        assertNull(failedRow.getPublishedAt());
        verify(repository).markPublished(eq(okRow.getId()), any(Instant.class));
        verify(repository, never()).markPublished(eq(failedRow.getId()), any());
    }

    @Test
    void handlesCorruptedPayloadGracefullyWithoutCrashingBatch() {
        OutboxMessageEntity corrupted = OutboxMessageEntityTestBuilder.pending(
                UUID.randomUUID(), "ExecutionCompleted", "{invalid-json");
        String validId = UUID.randomUUID().toString();
        OutboxMessageEntity valid = executionCompletedRow(validId, "COMPLETED");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(corrupted, valid));
        when(executionCompletedPublisher.publishAndConfirm(eq(validId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        relay.relayPendingMessages();

        assertNull(corrupted.getPublishedAt());
        verify(repository).save(corrupted);
        assertThat(corrupted.getAttempts()).isEqualTo(1);
        assertThat(corrupted.getLastError()).isNotNull();
        verify(repository).markPublished(eq(valid.getId()), any(Instant.class));
        verify(repository, never()).save(valid);
    }

    /** Issue #250: network IO against Kafka must happen outside of any database transaction. */
    @Test
    void networkIoOccursOutsideDatabaseTransactions() {
        String executionId = UUID.randomUUID().toString();
        OutboxMessageEntity row = executionCompletedRow(executionId, "COMPLETED");
        List<String> trace = new ArrayList<>();

        RecordingTransactionManager tracingTxManager = new RecordingTransactionManager(trace);
        OutboxRelay tracingRelay = new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, tracingTxManager, PRODUCER_ID, 100, 5);

        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenAnswer(inv -> {
            trace.add("findPending");
            return List.of(row);
        });
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any())).thenAnswer(inv -> {
            trace.add("kafkaPublish");
            return CONFIRMED;
        });
        when(repository.markPublished(eq(row.getId()), any(Instant.class))).thenAnswer(inv -> {
            trace.add("markPublished");
            return 1;
        });

        tracingRelay.relayPendingMessages();

        assertThat(trace).containsExactly(
                "begin", "findPending", "commit",
                "kafkaPublish",
                "begin", "markPublished", "commit");
    }

    @Test
    void rejectsNonPositiveBatchSize() {
        IllegalArgumentException zeroEx = assertThrows(IllegalArgumentException.class,
                () -> new OutboxRelay(repository, executionCompletedPublisher, objectMapper,
                        transactionManager, PRODUCER_ID, 0, 5));
        assertThat(zeroEx.getMessage()).contains("app.outbox.relay.batch-size must be positive");

        IllegalArgumentException negativeEx = assertThrows(IllegalArgumentException.class,
                () -> new OutboxRelay(repository, executionCompletedPublisher, objectMapper,
                        transactionManager, PRODUCER_ID, -1, 5));
        assertThat(negativeEx.getMessage()).contains("app.outbox.relay.batch-size must be positive");
    }

    @Test
    void rejectsNonPositiveMaxAttempts() {
        assertThrows(IllegalArgumentException.class, () -> new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 100, 0));
        assertThrows(IllegalArgumentException.class, () -> new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 100, -1));
    }

    @Test
    void asksForDueRowsWithTheInstantOfTheInjectedClock() {
        Instant now = Instant.parse("2026-10-19T12:00:00Z");
        OutboxRelay fixedClockRelay = new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 42, 5);
        fixedClockRelay.setClock(Clock.fixed(now, ZoneOffset.UTC));
        when(repository.findPendingOrderedByCreatedAtSkipLocked(42, now)).thenReturn(List.of());

        fixedClockRelay.relayPendingMessages();

        verify(repository).findPendingOrderedByCreatedAtSkipLocked(42, now);
    }

    @Test
    void relayPendingMessagesPassesConfiguredBatchSizeToRepository() {
        OutboxRelay customRelay = new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 42, 5);
        when(repository.findPendingOrderedByCreatedAtSkipLocked(eq(42), any(Instant.class))).thenReturn(List.of());

        customRelay.relayPendingMessages();

        verify(repository).findPendingOrderedByCreatedAtSkipLocked(eq(42), any(Instant.class));
    }

    @Test
    void relayPendingMessagesRequestsBatchSizePlusQuarantinedCountFromRepository() {
        OutboxRelay customRelay = new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 10, 1);

        UUID corruptId = UUID.randomUUID();
        OutboxMessageEntity corruptRow = OutboxMessageEntityTestBuilder.pending(
                corruptId, "ExecutionCompleted", "{bad-json");

        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(corruptRow));

        customRelay.relayPendingMessages();
        customRelay.relayPendingMessages();

        verify(repository, times(2)).findPendingOrderedByCreatedAtSkipLocked(eq(10), any(Instant.class));
    }

    @Test
    void quarantinesFailingRowAfterMaxAttemptsAndSkipsItWithoutLogging() {
        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(OutboxRelay.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);

        try {
            OutboxRelay relayWithMaxAttempts = new OutboxRelay(
                    repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 100, 2);

            UUID corruptId = UUID.randomUUID();
            OutboxMessageEntity corruptRow = OutboxMessageEntityTestBuilder.pending(
                    corruptId, "ExecutionCompleted", "{not-valid-json");

            String healthyId = UUID.randomUUID().toString();
            OutboxMessageEntity healthyRow = executionCompletedRow(healthyId, "COMPLETED");

            when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class)))
                    .thenReturn(List.of(corruptRow, healthyRow));
            when(executionCompletedPublisher.publishAndConfirm(eq(healthyId), any(), any(), any(), any()))
                    .thenReturn(CONFIRMED);

            relayWithMaxAttempts.relayPendingMessages();

            assertNull(corruptRow.getPublishedAt());
            verify(repository).markPublished(eq(healthyRow.getId()), any(Instant.class));

            when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class)))
                    .thenReturn(List.of(corruptRow));

            relayWithMaxAttempts.relayPendingMessages();

            long quarantineLogs = appender.list.stream()
                    .filter(event -> event.getLevel().equals(ch.qos.logback.classic.Level.ERROR))
                    .filter(event -> event.getFormattedMessage().contains("cuarentena")
                            && event.getFormattedMessage().contains(corruptRow.getId().toString()))
                    .count();
            assertThat(quarantineLogs).isEqualTo(1);

            long errorsForCorruptRowBeforeCycle3 = errorsMentioning(appender, corruptRow.getId());

            String anotherHealthyId = UUID.randomUUID().toString();
            OutboxMessageEntity anotherHealthyRow = executionCompletedRow(anotherHealthyId, "COMPLETED");
            when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class)))
                    .thenReturn(List.of(corruptRow, anotherHealthyRow));
            when(executionCompletedPublisher.publishAndConfirm(eq(anotherHealthyId), any(), any(), any(), any()))
                    .thenReturn(CONFIRMED);

            relayWithMaxAttempts.relayPendingMessages();

            verify(repository).markPublished(eq(anotherHealthyRow.getId()), any(Instant.class));
            assertThat(errorsMentioning(appender, corruptRow.getId())).isEqualTo(errorsForCorruptRowBeforeCycle3);
        } finally {
            logger.detachAppender(appender);
        }
    }

    private static long errorsMentioning(
            final ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender,
            final UUID rowId) {
        return appender.list.stream()
                .filter(event -> event.getLevel().equals(ch.qos.logback.classic.Level.ERROR))
                .filter(event -> event.getFormattedMessage().contains(rowId.toString()))
                .count();
    }

    @Test
    void failuresOfARowThatLeftThePendingListDoNotCountTowardsItsQuarantineWhenItReturns() {
        OutboxRelay relayWithMaxAttempts = new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 10, 2);
        OutboxMessageEntity corruptRow = OutboxMessageEntityTestBuilder.pending(
                UUID.randomUUID(), "ExecutionCompleted", "{not-valid-json");

        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class)))
                .thenReturn(List.of(corruptRow))
                .thenReturn(List.of())
                .thenReturn(List.of(corruptRow))
                .thenReturn(List.of(corruptRow));

        for (int cycle = 0; cycle < 4; cycle++) {
            relayWithMaxAttempts.relayPendingMessages();
        }

        verify(repository, times(4)).findPendingOrderedByCreatedAtSkipLocked(eq(10), any(Instant.class));
        verify(repository, never()).findPendingOrderedByCreatedAtSkipLocked(eq(11), any(Instant.class));
    }

    @Test
    void aPublisherThatDoesNotConfirmNeverPutsARowInQuarantine() {
        OutboxRelay relayWithMaxAttempts = new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 10, 2);
        String rowId = UUID.randomUUID().toString();
        OutboxMessageEntity row = executionCompletedRow(rowId, "COMPLETED");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(row));
        when(executionCompletedPublisher.publishAndConfirm(eq(rowId), any(), any(), any(), any()))
                .thenReturn(BROKER_UNAVAILABLE);
        when(repository.findById(row.getId())).thenReturn(Optional.of(row));

        for (int cycle = 0; cycle < 5; cycle++) {
            relayWithMaxAttempts.relayPendingMessages();
        }

        verify(executionCompletedPublisher, times(5)).publishAndConfirm(eq(rowId), any(), any(), any(), any());
        verify(repository, times(5)).findPendingOrderedByCreatedAtSkipLocked(eq(10), any(Instant.class));
        assertNull(row.getPublishedAt());
    }

    @Test
    void rowPublishingSuccessfullyClearsFailureCounter() {
        OutboxRelay relayWithMaxAttempts = new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 100, 2);

        String id = UUID.randomUUID().toString();
        OutboxMessageEntity corruptRow = OutboxMessageEntityTestBuilder.pending(
                UUID.fromString(id), "ExecutionCompleted", "{bad-json");

        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(corruptRow));
        relayWithMaxAttempts.relayPendingMessages();
        assertNull(corruptRow.getPublishedAt());

        OutboxMessageEntity fixedRow = executionCompletedRow(id, "COMPLETED");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(fixedRow));
        when(executionCompletedPublisher.publishAndConfirm(eq(id), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        relayWithMaxAttempts.relayPendingMessages();
        verify(repository).markPublished(eq(fixedRow.getId()), any(Instant.class));

        OutboxMessageEntity failedAgain = OutboxMessageEntityTestBuilder.pending(
                UUID.fromString(id), "ExecutionCompleted", "{bad-json-again");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(failedAgain));
        relayWithMaxAttempts.relayPendingMessages();

        ch.qos.logback.classic.Logger logger = (ch.qos.logback.classic.Logger)
                org.slf4j.LoggerFactory.getLogger(OutboxRelay.class);
        ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent> appender =
                new ch.qos.logback.core.read.ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        try {
            when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(failedAgain));
            relayWithMaxAttempts.relayPendingMessages();

            long quarantineLogs = appender.list.stream()
                    .filter(event -> event.getLevel().equals(ch.qos.logback.classic.Level.ERROR))
                    .filter(event -> event.getFormattedMessage().contains("cuarentena"))
                    .count();
            assertThat(quarantineLogs).isEqualTo(1);
        } finally {
            logger.detachAppender(appender);
        }
    }

    /** Issue #563: a broker that stays down for more than max-attempts cycles never quarantines a valid row. */
    @Test
    void aBrokerDownForMoreThanMaxAttemptsCyclesNeverQuarantinesTheRow() {
        String rowId = UUID.randomUUID().toString();
        OutboxMessageEntity row = executionCompletedRow(rowId, "COMPLETED");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(row));
        when(repository.findById(row.getId())).thenReturn(Optional.of(row));
        when(executionCompletedPublisher.publishAndConfirm(eq(rowId), any(), any(), any(), any()))
                .thenReturn(BROKER_UNAVAILABLE);
        Instant now = Instant.parse("2026-10-22T10:00:00Z");
        relay.setClock(Clock.fixed(now, ZoneOffset.UTC));

        for (int cycle = 0; cycle < 6; cycle++) {
            relay.relayPendingMessages();
        }

        assertThat(row.getStatus()).isEqualTo("PENDING");
        assertThat(row.getAttempts()).isZero();
        assertThat(row.getQuarantinedAt()).isNull();
        assertThat(row.getTransientFailures()).isEqualTo(6);
        assertThat(row.getNextRetryAt()).isEqualTo(now.plusSeconds(160));
        assertThat(row.getLastError()).isNotBlank();
    }

    @Test
    void aPublisherThatThrowsIsATransientFailureAndNeverQuarantines() {
        String rowId = UUID.randomUUID().toString();
        OutboxMessageEntity row = executionCompletedRow(rowId, "COMPLETED");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(row));
        when(repository.findById(row.getId())).thenReturn(Optional.of(row));
        when(executionCompletedPublisher.publishAndConfirm(eq(rowId), any(), any(), any(), any()))
                .thenThrow(new IllegalStateException("producer closed"));

        for (int cycle = 0; cycle < 6; cycle++) {
            relay.relayPendingMessages();
        }

        assertThat(row.getStatus()).isEqualTo("PENDING");
        assertThat(row.getAttempts()).isZero();
        assertThat(row.getTransientFailures()).isEqualTo(6);
        assertThat(row.getLastError()).contains("producer closed");
    }

    @Test
    void aDatabaseFailureMarkingTheRowPublishedIsTransient() {
        String rowId = UUID.randomUUID().toString();
        OutboxMessageEntity row = executionCompletedRow(rowId, "COMPLETED");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(row));
        when(repository.findById(row.getId())).thenReturn(Optional.of(row));
        when(executionCompletedPublisher.publishAndConfirm(eq(rowId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);
        doThrow(new DataAccessResourceFailureException("db down"))
                .when(repository).markPublished(eq(row.getId()), any(Instant.class));

        relay.relayPendingMessages();

        assertThat(row.getAttempts()).isZero();
        assertThat(row.getTransientFailures()).isEqualTo(1);
        assertThat(row.getNextRetryAt()).isNotNull();
        assertThat(row.getLastError()).contains("db down");
    }

    @Test
    void backoffGrowsWithEachTransientFailureAndStopsAtTheConfiguredCap() {
        OutboxRelay shortCap = new OutboxRelay(repository, executionCompletedPublisher, objectMapper,
                transactionManager, PRODUCER_ID, 100, 5);
        shortCap.setRetryDelays(1_000L, 4_000L);
        Instant now = Instant.parse("2026-10-22T10:00:00Z");
        shortCap.setClock(Clock.fixed(now, ZoneOffset.UTC));
        String rowId = UUID.randomUUID().toString();
        OutboxMessageEntity row = executionCompletedRow(rowId, "COMPLETED");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(row));
        when(repository.findById(row.getId())).thenReturn(Optional.of(row));
        when(executionCompletedPublisher.publishAndConfirm(eq(rowId), any(), any(), any(), any()))
                .thenReturn(BROKER_UNAVAILABLE);

        List<Instant> retries = new ArrayList<>();
        for (int cycle = 0; cycle < 5; cycle++) {
            shortCap.relayPendingMessages();
            retries.add(row.getNextRetryAt());
        }

        assertThat(retries).containsExactly(
                now.plusSeconds(1), now.plusSeconds(2), now.plusSeconds(4), now.plusSeconds(4), now.plusSeconds(4));
    }

    @Test
    void aFailureRecordingTheTransientFailureDoesNotResumeTheBatch() {
        String failingId = UUID.randomUUID().toString();
        String okId = UUID.randomUUID().toString();
        OutboxMessageEntity failingRow = executionCompletedRow(failingId, "COMPLETED");
        OutboxMessageEntity okRow = executionCompletedRow(okId, "TIMEOUT");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(failingRow, okRow));
        when(repository.findById(failingRow.getId()))
                .thenReturn(Optional.of(failingRow))
                .thenThrow(new DataAccessResourceFailureException("db down"));
        when(executionCompletedPublisher.publishAndConfirm(eq(failingId), any(), any(), any(), any()))
                .thenReturn(BROKER_UNAVAILABLE);
        when(executionCompletedPublisher.publishAndConfirm(eq(okId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        relay.relayPendingMessages();

        verify(repository, never()).markPublished(eq(okRow.getId()), any(Instant.class));
        verify(executionCompletedPublisher, never()).publishAndConfirm(eq(okId), any(), any(), any(), any());
    }

    /** Issue #563: a payload that can never be parsed is a contract failure and still goes to quarantine. */
    @Test
    void aPayloadWithoutDataIsAContractFailureAndEndsInQuarantine() {
        OutboxRelay strict = new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 100, 2);
        OutboxMessageEntity row = OutboxMessageEntityTestBuilder.pending(
                UUID.randomUUID(), "ExecutionCompleted", "{\"specversion\":\"1.0\",\"id\":\"x\"}");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(row));

        strict.relayPendingMessages();
        strict.relayPendingMessages();

        assertThat(row.getStatus()).isEqualTo("QUARANTINED");
        assertThat(row.getAttempts()).isEqualTo(2);
        assertThat(row.getTransientFailures()).isZero();
        assertThat(row.getNextRetryAt()).isNull();
        verify(executionCompletedPublisher, never()).publishAndConfirm(any(), any(), any(), any(), any());
    }

    @Test
    void rejectsInvalidRetryDelays() {
        assertThrows(IllegalArgumentException.class, () -> relay.setRetryDelays(0L, 1_000L));
        assertThrows(IllegalArgumentException.class, () -> relay.setRetryDelays(2_000L, 1_000L));
    }

    private OutboxMessageEntity executionCompletedRow(String executionId, String status) {
        try {
            ExecutionCompletedEvent event = ExecutionCompletedEvent.create(new ExecutionCompletedData(
                    executionId, "idem-" + executionId, "student-1", "course-1", status));
            String payload = objectMapper.writeValueAsString(event);
            return OutboxMessageEntityTestBuilder.pending(
                    UUID.fromString(executionId), "ExecutionCompleted", payload);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
    @Test
    void quarantinesARowWithoutOrganizationAndKeepsRelayingTheRest() {
        final OutboxRelay relayWithMaxAttempts = new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 100, 1);
        final String orphanId = UUID.randomUUID().toString();
        final OutboxMessageEntity orphan = executionCompletedRow(orphanId, "COMPLETED");
        org.springframework.test.util.ReflectionTestUtils.setField(orphan, "organizationId", null);
        final String healthyId = UUID.randomUUID().toString();
        final OutboxMessageEntity healthy = executionCompletedRow(healthyId, "COMPLETED");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(orphan, healthy));
        when(executionCompletedPublisher.publishAndConfirm(eq(healthyId), any(), any(), any(), any()))
                .thenReturn(CONFIRMED);

        relayWithMaxAttempts.relayPendingMessages();

        assertNull(orphan.getPublishedAt());
        verify(executionCompletedPublisher, never()).publishAndConfirm(eq(orphanId), any(), any(), any(), any());
        verify(repository, never()).markPublished(eq(orphan.getId()), any());
        verify(repository).markPublished(eq(healthy.getId()), any(Instant.class));
    }

    @Test
    void recordsPublishFailureWhenKafkaDoesNotConfirm() throws Exception {
        final OutboxRelayMetrics outboxMetrics = mock(OutboxRelayMetrics.class);
        final OutboxRelay relayWithMetrics = new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 100, 5);
        relayWithMetrics.setMetrics(outboxMetrics);
        final String executionId = UUID.randomUUID().toString();
        final OutboxMessageEntity completed = executionCompletedRow(executionId, "COMPLETED");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(completed));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any())).thenReturn(BROKER_UNAVAILABLE);

        relayWithMetrics.relayPendingMessages();

        verify(outboxMetrics).recordPublishFailure();
        assertNull(completed.getPublishedAt());
    }

    @Test
    void recordsPublishFailureWhenExceptionOccursDuringRelay() throws Exception {
        final OutboxRelayMetrics outboxMetrics = mock(OutboxRelayMetrics.class);
        final OutboxRelay relayWithMetrics = new OutboxRelay(
                repository, executionCompletedPublisher, objectMapper, transactionManager, PRODUCER_ID, 100, 5);
        relayWithMetrics.setMetrics(outboxMetrics);
        final String executionId = UUID.randomUUID().toString();
        final OutboxMessageEntity completed = executionCompletedRow(executionId, "COMPLETED");
        when(repository.findPendingOrderedByCreatedAtSkipLocked(anyInt(), any(Instant.class))).thenReturn(List.of(completed));
        when(executionCompletedPublisher.publishAndConfirm(eq(executionId), any(), any(), any(), any())).thenThrow(new RuntimeException("Kafka down"));

        relayWithMetrics.relayPendingMessages();

        verify(outboxMetrics).recordPublishFailure();
    }
}
