package ar.edu.utn.frc.tup.p4.executions.adapter;

import ar.edu.utn.frc.tup.p4.executions.adapter.persistence.OutboxMessageEntity;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedData;
import ar.edu.utn.frc.tup.p4.messaging.events.ExecutionCompletedEvent;
import java.util.UUID;

/** Applies the organization and trace context stored on an outbox row to the event it carries. */
final class OutboxDurableContext {

    private OutboxDurableContext() {
    }

    /** Resolves the required owning organization of a row.
     * @param row outbox row
     * @return organization that owns the row
     * @throws OutboxContractViolationException if the row has no organization, so the relay quarantines it
     */
    static UUID organizationOf(final OutboxMessageEntity row) {
        final UUID organizationId = row.getOrganizationId();
        if (organizationId == null) {
            throw new OutboxContractViolationException("Outbox row " + row.getId() + " has no organization");
        }
        return organizationId;
    }

    /** Rebuilds the stored event with the durable organization and trace context of its row.
     * @param event event deserialized from the row payload
     * @param row outbox row that carries the durable context
     * @return event carrying the row organization and traceparent
     */
    static ExecutionCompletedEvent apply(final ExecutionCompletedEvent event, final OutboxMessageEntity row) {
        final ExecutionCompletedData stored = event.data();
        final ExecutionCompletedData data = new ExecutionCompletedData(stored.executionId(), stored.idempotencyKey(),
                stored.studentId(), stored.courseId(), stored.status(), stored.profileId(), stored.finishedAt(),
                stored.attemptId(), stored.sha(), stored.score(), stored.runnerImageDigest(), stored.executorKind(),
                stored.failureCause(), stored.runNumber(), stored.outcome(), stored.toolVersion(),
                organizationOf(row).toString());
        return new ExecutionCompletedEvent(event.specversion(), event.id(), event.source(), event.type(), event.time(),
                event.datacontenttype(), event.dataschema(), row.getTraceparent(), data);
    }
}
