package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.TargetOption;
import ar.edu.utn.frc.tup.p4.grading.domain.port.TargetOptions;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Persistence adapter implementing {@link TargetOptions} over
 * {@link PipelineTargetJpaRepository} (HU-10.3-T2).
 */
@Component
public class TargetOptionsAdapter implements TargetOptions {

    /** Spring Data repository for pipeline target entities. */
    private final PipelineTargetJpaRepository repository;

    /**
     * Creates the adapter with its backing repository.
     *
     * @param targetRepository pipeline target repository
     */
    public TargetOptionsAdapter(final PipelineTargetJpaRepository targetRepository) {
        this.repository = Objects.requireNonNull(targetRepository, "targetRepository");
    }

    /** {@inheritDoc} */
    @Override
    public List<TargetOption> findActiveOrderedById() {
        return repository.findByActiveTrueOrderByIdAsc().stream()
                .map(TargetOptionsAdapter::toOption)
                .toList();
    }

    /** {@inheritDoc} */
    @Override
    public Optional<TargetOption> findById(final long id) {
        return repository.findById(id).map(TargetOptionsAdapter::toOption);
    }

    /** {@inheritDoc} */
    @Override
    public Optional<TargetOption> findDefault() {
        return repository.findByDefaultTargetTrueAndActiveTrue()
                .map(TargetOptionsAdapter::toOption);
    }

    private static TargetOption toOption(final PipelineTargetEntity entity) {
        return new TargetOption(
                entity.getId(),
                entity.getName(),
                PipelineTargetKind.valueOf(entity.getKind()),
                entity.isDefaultTarget(),
                entity.isActive());
    }
}
