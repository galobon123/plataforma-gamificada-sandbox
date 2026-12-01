package ar.edu.utn.frc.tup.p4.sqlops.domain;

import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationInput;
import ar.edu.utn.frc.tup.p4.sqlcontract.SqlOperationResult;
import java.time.Instant;
import java.util.UUID;

/** Durable execution state, independent of academic attempt status.
 * @param id operation identity
 * @param owner authorized service identity
 * @param input immutable admitted input
 * @param image immutable execution image
 * @param state lifecycle state
 * @param lease fencing token, null outside a claimed run
 * @param attempts executions started
 * @param result complete result, null before completion
 * @param createdAt admission time
 * @param updatedAt last transition
 */
public record SqlWorkRecord(UUID id, String owner, SqlOperationInput input, String image,
                            State state, UUID lease, int attempts, SqlOperationResult result,
                            Instant createdAt, Instant updatedAt) {
    /** Terminal and recoverable SQL execution states. */
    public enum State {
        /** Durably waiting for a worker. */
        QUEUED,
        /** Claimed by a fenced worker. */
        RUNNING,
        /** Complete, correlated report available. */
        COMPLETED,
        /** Infrastructure retries exhausted; may be explicitly retried by the owning service. */
        FAILED,
        /** Cancellation requested; the worker must stop its container. */
        CANCELLED
    }
}
