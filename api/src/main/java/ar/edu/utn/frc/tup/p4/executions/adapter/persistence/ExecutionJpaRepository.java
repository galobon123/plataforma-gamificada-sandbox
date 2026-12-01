package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.Execution;
import ar.edu.utn.frc.tup.p4.executions.domain.port.ExecutionRepository;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Implementation of {@link ExecutionRepository}.
 */
@Repository
public class ExecutionJpaRepository implements ExecutionRepository {

    /** Spring Data repository delegate. */
    private final SpringDataExecutionRepository springDataRepository;

    /** @param springDataExecutionRepository Spring Data repository */
    public ExecutionJpaRepository(final SpringDataExecutionRepository springDataExecutionRepository) {
        this.springDataRepository = springDataExecutionRepository;
    }

    /**
     * Inserts execution atomically with ON CONFLICT DO NOTHING.
     */
    @Override
    @Transactional
    public boolean saveIfAbsent(final Execution execution) {
        final int rowsInserted = springDataRepository.insertIfAbsent(ExecutionEntity.fromDomain(execution));

        return rowsInserted > 0;
    }

    /**
     * Finds an execution by ID.
     *
     * @param executionId execution identifier
     * @return matching execution, if present
     */
    @Override
    public Optional<Execution> findById(final String executionId) {
        return parseId(executionId)
                .flatMap(springDataRepository::findById)
                .map(ExecutionEntity::toDomain);
    }

    /** Finds an execution by key only within the requested organization.
     * @param idempotencyKey idempotency key
     * @param organizationId organization scope
     * @return matching execution, if present
     */
    @Override
    public Optional<Execution> findByIdempotencyKey(final String idempotencyKey, final UUID organizationId) {
        return springDataRepository.findByOrganizationIdAndIdempotencyKey(organizationId, idempotencyKey)
                .map(ExecutionEntity::toDomain);
    }

    private Optional<UUID> parseId(final String executionId) {
        try {
            return Optional.of(UUID.fromString(executionId));
        } catch (IllegalArgumentException | NullPointerException ex) {
            return Optional.empty();
        }
    }
}
