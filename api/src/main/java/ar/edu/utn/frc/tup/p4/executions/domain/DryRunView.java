package ar.edu.utn.frc.tup.p4.executions.domain;

import java.time.Instant;
import java.util.UUID;

/**
 * @param dryRunId     id of the dry-run, also of its job
 * @param state        internal state of the job (V13)
 * @param configSha256 hex SHA-256 of the draft
 * @param createdAt    instant the dry-run was accepted
 * @param completedAt  instant it ended, null while in flight
 * @param requestedBy  X-User-Id of the teacher who requested the dry-run
 * @param outcome      the result and its score
 * @param failureCause recorded infrastructure failure cause, null when successful or unclassified
 */
// HU-9.2-T6, Fix #415: read model of a dry-run for its GET.
public record DryRunView(UUID dryRunId, String state, String configSha256, Instant createdAt,
        Instant completedAt, String requestedBy, DryRunOutcome outcome, String failureCause) {

    /**
     * Backward-compatible 7-parameter constructor.
     * @param id           id of the dry-run, also of its job
     * @param jobState     internal state of the job
     * @param sha          hex SHA-256 of the draft
     * @param created      instant the dry-run was accepted
     * @param completed    instant it ended, null while in flight
     * @param teacher      X-User-Id of the teacher who requested the dry-run
     * @param runOutcome   the result and its score
     */
    public DryRunView(final UUID id, final String jobState, final String sha,
                      final Instant created, final Instant completed, final String teacher,
                      final DryRunOutcome runOutcome) {
        this(id, jobState, sha, created, completed, teacher, runOutcome, null);
    }
}
