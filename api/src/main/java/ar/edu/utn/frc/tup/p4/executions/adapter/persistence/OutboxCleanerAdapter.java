package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.port.OutboxCleaner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Objects;

/**
 * Adaptador de persistencia que implementa {@link OutboxCleaner} delegando
 * en {@link SpringDataOutboxRepository} (issue #398).
 */
@Component
public class OutboxCleanerAdapter implements OutboxCleaner {

    /** Repositorio Spring Data del outbox. */
    private final SpringDataOutboxRepository repository;

    /**
     * Construye el adaptador con el repositorio de outbox.
     *
     * @param outboxRepository repositorio Spring Data del outbox
     */
    public OutboxCleanerAdapter(final SpringDataOutboxRepository outboxRepository) {
        this.repository = Objects.requireNonNull(outboxRepository, "repository cannot be null");
    }

    /** {@inheritDoc} */
    @Override
    @Transactional
    public int purgePublishedBefore(final Instant cutoff, final int batchSize) {
        Objects.requireNonNull(cutoff, "cutoff cannot be null");
        if (batchSize <= 0) {
            throw new IllegalArgumentException("batchSize must be positive, got " + batchSize);
        }
        return repository.deletePublishedBefore(cutoff, batchSize);
    }
}
