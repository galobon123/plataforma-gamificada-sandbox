package ar.edu.utn.frc.tup.p4.grading.domain.profile;

import java.time.Instant;
import java.util.Objects;

/**
 * Domain representation of a persistent profile audit record (#403).
 *
 * @param profileId identifier of the affected profile
 * @param action administrative mutation action (e.g. CREATE, UPDATE, ACTIVATE, DEACTIVATE)
 * @param author authenticated user id or anonymous principal
 * @param beforeState bounded snapshot before mutation, or null on creation
 * @param afterState bounded snapshot after mutation, or null on deletion
 * @param createdAt timestamp of the audit entry
 */
public record ProfileAuditEntry(
        String profileId,
        String action,
        String author,
        ProfileAuditSnapshot beforeState,
        ProfileAuditSnapshot afterState,
        Instant createdAt) {

    /**
     * Compact constructor validating required fields.
     */
    public ProfileAuditEntry {
        Objects.requireNonNull(profileId, "profileId");
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(author, "author");
        Objects.requireNonNull(createdAt, "createdAt");
    }
}
