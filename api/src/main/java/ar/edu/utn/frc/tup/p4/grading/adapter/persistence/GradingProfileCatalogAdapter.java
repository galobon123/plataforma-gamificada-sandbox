package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.port.ProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileCatalog;
import ar.edu.utn.frc.tup.p4.grading.domain.port.GradingProfileWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardSelector;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.CardType;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.GradingProfile;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Persistence adapter implementing {@link GradingProfileCatalog},
 * {@link GradingProfileWriter} and {@link ProfileCatalog}.
 */
@Component
public final class GradingProfileCatalogAdapter
        implements GradingProfileCatalog, GradingProfileWriter, ProfileCatalog {

    /** Spring Data repository for profile entities. */
    private final GradingProfileRepository repository;

    /** Time source for last-update timestamps. */
    private final Clock clock;

    /**
     * Creates the adapter with required dependencies.
     *
     * @param newRepository repository for profile entities
     * @param newClock time source for update timestamps
     */
    public GradingProfileCatalogAdapter(final GradingProfileRepository newRepository,
                                        final Clock newClock) {
        this.repository = Objects.requireNonNull(newRepository, "repository");
        this.clock = Objects.requireNonNull(newClock, "clock");
    }

    @Override
    public Optional<GradingProfile> find(final String id) {
        return repository.findById(id).map(this::toDomain);
    }

    @Override
    public List<GradingProfile> findAll() {
        return repository.findAllByOrderByIdAsc().stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<GradingProfile> findActive() {
        return repository.findByActiveTrueOrderByIdAsc().stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public boolean supports(final String profileId) {
        if (profileId == null || profileId.isBlank()) {
            return false;
        }
        return repository.existsByIdAndActiveTrue(profileId);
    }

    @Override
    public Set<String> supportedProfiles() {
        return Set.copyOf(repository.findActiveIds());
    }

    private GradingProfile toDomain(final GradingProfileEntity entity) {
        try {
            return new GradingProfile(
                    entity.getId(),
                    entity.getDisplayName(),
                    entity.isActive(),
                    entity.getImage(),
                    entity.getDesktopToolchainImage(),
                    entity.getDesktopAlignmentNote(),
                    entity.getCpus(),
                    entity.getPids(),
                    entity.getMinTimeoutSec(),
                    entity.getMinMemoryMb(),
                    entity.getDefaultTimeoutSec(),
                    entity.getDefaultMemoryMb(),
                    entity.getMaxTimeoutSec(),
                    entity.getMaxMemoryMb(),
                    entity.getTimeoutOptionsSec(),
                    entity.getMemoryOptionsMb(),
                    entity.getCardTypes().stream().map(GradingProfileCatalogAdapter::toDomain).toList(),
                    entity.getToolVersion()
            );
        } catch (final IllegalArgumentException e) {
            throw new IllegalStateException("Unreadable catalog row for profile id: " + entity.getId(), e);
        }
    }

    private static CardType toDomain(final GradingProfileEntity.CardTypeJson json) {
        final List<CardSelector> selectors = json.selectors() == null
                ? List.of()
                : json.selectors().stream()
                        .map(s -> new CardSelector(s.field(), s.label(), s.format(), s.min(), s.max()))
                        .toList();
        return new CardType(json.id(), json.label(), selectors);
    }

    private static GradingProfileEntity.CardTypeJson toJson(final CardType cardType) {
        final List<GradingProfileEntity.CardSelectorJson> selectors = cardType.selectors() == null
                ? List.of()
                : cardType.selectors().stream()
                        .map(s -> new GradingProfileEntity.CardSelectorJson(
                                s.field(), s.label(), s.format(), s.min(), s.max()))
                        .toList();
        return new GradingProfileEntity.CardTypeJson(cardType.id(), cardType.label(), selectors);
    }

    @Override
    public GradingProfile save(final GradingProfile profile) {
        Objects.requireNonNull(profile, "profile");
        final Instant createdAt = repository.findById(profile.id())
                .map(GradingProfileEntity::getCreatedAt)
                .orElse(null);
        return persist(profile, createdAt);
    }

    @Override
    public GradingProfile insert(final GradingProfile profile) {
        Objects.requireNonNull(profile, "profile");
        return persist(profile, null);
    }

    private GradingProfile persist(final GradingProfile profile, final Instant createdAt) {
        final GradingProfileEntity entity = new GradingProfileEntity(
                profile.id(),
                profile.displayName(),
                profile.active(),
                profile.image(),
                profile.desktopToolchainImage(),
                profile.desktopAlignmentNote(),
                profile.cpus(),
                profile.pids(),
                profile.minTimeoutSec(),
                profile.minMemoryMb(),
                profile.defaultTimeoutSec(),
                profile.defaultMemoryMb(),
                profile.maxTimeoutSec(),
                profile.maxMemoryMb(),
                profile.timeoutOptionsSec(),
                profile.memoryOptionsMb(),
                profile.cardTypes().stream().map(GradingProfileCatalogAdapter::toJson).toList(),
                profile.toolVersion(),
                createdAt,
                clock.instant()
        );
        repository.saveAndFlush(entity);
        return profile;
    }
}
