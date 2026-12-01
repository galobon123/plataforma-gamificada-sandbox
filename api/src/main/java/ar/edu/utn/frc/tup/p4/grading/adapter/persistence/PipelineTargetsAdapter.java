package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.port.PipelineTargets;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTarget;
import ar.edu.utn.frc.tup.p4.grading.domain.target.PipelineTargetKind;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;

/**
 * Persistence adapter implementing {@link PipelineTargets} over
 * {@link PipelineTargetJpaRepository} (HU-10.1-T2).
 */
@Component
public final class PipelineTargetsAdapter implements PipelineTargets {

    /** Underlying Spring Data JPA repository. */
    private final PipelineTargetJpaRepository repository;

    /** Source of the fallback timestamps. */
    private final Clock clock;

    /**
     * Creates the adapter with the required JPA repository.
     *
     * @param jpaRepository JPA repository for {@link PipelineTargetEntity}
     * @param targetsClock source of the timestamps the database has not returned yet
     */
    public PipelineTargetsAdapter(final PipelineTargetJpaRepository jpaRepository, final Clock targetsClock) {
        this.repository = Objects.requireNonNull(jpaRepository, "jpaRepository");
        this.clock = Objects.requireNonNull(targetsClock, "targetsClock");
    }

    @Override
    public List<PipelineTarget> findAll() {
        return repository.findAllByOrderByIdAsc()
                .stream()
                .map(PipelineTargetsAdapter::toDomain)
                .toList();
    }

    @Override
    public Optional<PipelineTarget> findById(final long id) {
        return repository.findById(id).map(PipelineTargetsAdapter::toDomain);
    }

    @Override
    public Optional<PipelineTarget> findByJobId(final long jobId) {
        return repository.findByJobId(jobId).map(PipelineTargetsAdapter::toDomain);
    }

    @Override
    public Optional<PipelineTarget> findByNameIgnoreCase(final String name) {
        Objects.requireNonNull(name, "name");
        return repository.findByNameIgnoreCase(name).map(PipelineTargetsAdapter::toDomain);
    }

    @Override
    public Optional<PipelineTarget> findDefault() {
        return repository.findByDefaultTargetTrue().map(PipelineTargetsAdapter::toDomain);
    }

    @Override
    public PipelineTarget save(final PipelineTarget target) {
        Objects.requireNonNull(target, "target");
        final Instant now = target.updatedAt() != null ? target.updatedAt() : clock.instant();
        final Instant createdAt = target.createdAt() != null ? target.createdAt() : now;
        final PipelineTargetEntity entity = new PipelineTargetEntity(
                target.id(),
                target.name(),
                target.kind().name(),
                target.repo(),
                target.workflow(),
                target.ref(),
                target.baseUrl(),
                target.credentialRef(),
                target.oidcRepositoryId(),
                target.oidcRepositoryOwnerId(),
                target.active(),
                target.defaultTarget(),
                createdAt,
                now,
                target.updatedBy()
        );
        final PipelineTargetEntity saved = repository.saveAndFlush(entity);
        return toDomain(saved);
    }

    @Override
    public void clearDefaultTarget() {
        repository.clearDefaultTarget();
    }

    @Override
    public void deleteById(final long id) {
        repository.deleteById(id);
        repository.flush();
    }

    private static PipelineTarget toDomain(final PipelineTargetEntity entity) {
        return new PipelineTarget(
                entity.getId(),
                entity.getName(),
                PipelineTargetKind.valueOf(entity.getKind()),
                entity.getRepo(),
                entity.getWorkflow(),
                entity.getRef(),
                entity.getBaseUrl(),
                entity.getCredentialRef(),
                entity.getOidcRepositoryId(),
                entity.getOidcRepositoryOwnerId(),
                entity.isActive(),
                entity.isDefaultTarget(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getUpdatedBy()
        );
    }
}
