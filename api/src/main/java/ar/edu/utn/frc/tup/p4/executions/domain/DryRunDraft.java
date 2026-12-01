package ar.edu.utn.frc.tup.p4.executions.domain;

import java.util.Objects;
import java.util.UUID;

/**
 * @param dryRunId id of the dry-run, also of its job
 * @param profileId profile read from the validated draft
 * @param inputs model solution, private tests and their path
 * @param draftConfig the draft grading.yml as received
 * @param configSha256 hex SHA-256 of the UTF-8 bytes of the draft
 * @param requestedBy X-User-Id of the teacher, for audit
 * @param organizationId owning organization
 */
// HU-9.2-T3: a validated dry-run, ready to be queued as a PENDING job.
public record DryRunDraft(UUID dryRunId, String profileId, GradingInputs inputs, String draftConfig,
                          String configSha256, String requestedBy, UUID organizationId) {

    /** Matches V24 {@code requested_by} VARCHAR(100). */
    public static final int MAX_REQUESTED_BY_LENGTH = 100;

    /** Rejects null components and a requester longer than the column. */
    public DryRunDraft {
        Objects.requireNonNull(dryRunId, "dryRunId");
        Objects.requireNonNull(profileId, "profileId");
        Objects.requireNonNull(inputs, "inputs");
        Objects.requireNonNull(draftConfig, "draftConfig");
        Objects.requireNonNull(configSha256, "configSha256");
        Objects.requireNonNull(requestedBy, "requestedBy");
        Objects.requireNonNull(organizationId, "organizationId");
        if (requestedBy.length() > MAX_REQUESTED_BY_LENGTH) {
            throw new IllegalArgumentException(
                    "requestedBy exceeds " + MAX_REQUESTED_BY_LENGTH + " characters");
        }
    }
}
