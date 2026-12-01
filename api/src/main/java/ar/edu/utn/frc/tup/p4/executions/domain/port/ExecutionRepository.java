package ar.edu.utn.frc.tup.p4.executions.domain.port;

import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import java.util.UUID;

import java.util.Optional;

/**
 * Persistence port for executions (HU-1.1-T3, T4).
 */
public interface ExecutionRepository {

    /**
     * @param executionId execution identifier to look up
     * @return the execution, or empty if not found
     */
    Optional<Execution> findById(String executionId);


    /** Finds an execution by idempotency key within its organization.
     * @param idempotencyKey the idempotency key
     * @param organizationId organization scope
     * @return the persisted execution with that key, if any
     */
    Optional<Execution> findByIdempotencyKey(String idempotencyKey, UUID organizationId);

    /**
     * Inserts the execution atomically if the idempotency key is unused.
     *
     * @param execution the execution to persist
     * @return {@code true} if inserted; {@code false} only on unique key conflict
     */
    boolean saveIfAbsent(Execution execution);
}
