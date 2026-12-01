package ar.edu.utn.frc.tup.p4.executions.domain.port;

import java.util.Optional;
import java.util.UUID;

/**
 * Remembers which execution each {@code Idempotency-Key} of a re-run (issue #555) was used for.
 * Joins the caller's transaction.
 */
public interface RegradeRegistry {

    /**
     * Serializes the requests that share a key until the transaction ends, so the second one sees
     * what the first recorded.
     *
     * @param idempotencyKey the key of the re-run request
     */
    void lock(String idempotencyKey);

    /**
     * @param idempotencyKey the key of the re-run request
     * @return the execution the key was already used for, empty when it is new
     */
    Optional<UUID> executionOf(String idempotencyKey);

    /**
     * @param idempotencyKey the key of the re-run request
     * @param executionId the execution that was re-run
     * @param requestedBy the teacher or admin who asked
     */
    void record(String idempotencyKey, UUID executionId, String requestedBy);
}
