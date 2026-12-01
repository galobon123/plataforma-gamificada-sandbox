package ar.edu.utn.frc.tup.p4.executions.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.port.OutboxRedrive;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Adaptador de persistencia que implementa {@link OutboxRedrive} delegando en
 * {@link SpringDataOutboxRepository} (issue #563).
 */
@Component
public class OutboxRedriveAdapter implements OutboxRedrive {

    /** Repositorio Spring Data del outbox. */
    private final SpringDataOutboxRepository repository;

    /**
     * Construye el adaptador con el repositorio de outbox.
     *
     * @param outboxRepository repositorio Spring Data del outbox
     */
    public OutboxRedriveAdapter(final SpringDataOutboxRepository outboxRepository) {
        this.repository = Objects.requireNonNull(outboxRepository, "repository cannot be null");
    }

    /** {@inheritDoc} */
    @Override
    public boolean redriveById(final UUID id) {
        Objects.requireNonNull(id, "id cannot be null");
        return repository.redriveQuarantinedById(id) > 0;
    }

    /** {@inheritDoc} */
    @Override
    public int redriveQuarantinedBetween(final Instant from, final Instant toExclusive) {
        Objects.requireNonNull(from, "from cannot be null");
        Objects.requireNonNull(toExclusive, "toExclusive cannot be null");
        if (!from.isBefore(toExclusive)) {
            throw new IllegalArgumentException("from must be before toExclusive, got " + from + " and " + toExclusive);
        }
        return repository.redriveQuarantinedBetween(from, toExclusive);
    }
}
