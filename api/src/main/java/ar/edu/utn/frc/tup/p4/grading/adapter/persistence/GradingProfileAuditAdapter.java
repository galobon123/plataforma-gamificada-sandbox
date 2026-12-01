package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.grading.domain.port.ProfileAuditWriter;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ProfileAuditEntry;
import ar.edu.utn.frc.tup.p4.grading.domain.profile.ProfileAuditSnapshot;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.io.UncheckedIOException;
import java.util.Objects;

/**
 * Persistence adapter implementing {@link ProfileAuditWriter} (#403).
 */
@Component
public final class GradingProfileAuditAdapter implements ProfileAuditWriter {

    /** Repository for audit log entities. */
    private final GradingProfileAuditRepository repository;

    /** JSON mapper for bounded snapshots. */
    private final ObjectMapper objectMapper;

    /**
     * Creates the audit adapter.
     *
     * @param newRepository audit log entity repository
     * @param newObjectMapper JSON object mapper
     */
    public GradingProfileAuditAdapter(final GradingProfileAuditRepository newRepository,
                                      final ObjectMapper newObjectMapper) {
        this.repository = Objects.requireNonNull(newRepository, "repository");
        this.objectMapper = Objects.requireNonNull(newObjectMapper, "objectMapper");
    }

    @Override
    public void record(final ProfileAuditEntry entry) {
        Objects.requireNonNull(entry, "entry");
        final String beforeJson = toJson(entry.beforeState());
        final String afterJson = toJson(entry.afterState());
        final GradingProfileAuditEntity entity = new GradingProfileAuditEntity(
                entry.profileId(),
                entry.action(),
                entry.author(),
                beforeJson,
                afterJson,
                entry.createdAt()
        );
        repository.save(entity);
    }

    private String toJson(final ProfileAuditSnapshot snapshot) {
        if (snapshot == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(snapshot);
        } catch (final JsonProcessingException e) {
            throw new UncheckedIOException("Failed to serialize profile audit snapshot", e);
        }
    }
}
