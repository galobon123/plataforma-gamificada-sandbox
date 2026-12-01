package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import ar.edu.utn.frc.tup.p4.shared.ToolVersionReader;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Columns the public GET reads from a {@code grading_job} row, in the shape the JPQL constructor expression
 * fills. The tool snapshot arrives as text and is never materialized: {@link #toView()} only picks the
 * version out of it, so a damaged snapshot cannot fail the read.
 *
 * @param executionId public execution being graded
 * @param state internal state of the machine
 * @param result normalized result JSON
 * @param scoreEarned points earned
 * @param scoreMax points available
 * @param gradingConfig JSON of grading_config
 * @param createdAt persisted creation instant
 * @param claimedAt persisted claim instant
 * @param completedAt persisted closing instant
 * @param attemptId student attempt identifier
 * @param sourceSha evaluated source commit
 * @param profileId evaluated profile identifier
 * @param failureCause recorded infrastructure failure cause
 * @param toolSnapshotText tool snapshot frozen at accept as JSON text, null for a legacy row
 * @param runnerImage runner image pinned by digest, null until frozen
 */
public record GradingJobViewRow(UUID executionId, String state, String result,
                                BigDecimal scoreEarned, BigDecimal scoreMax, String gradingConfig,
                                Instant createdAt, Instant claimedAt, Instant completedAt,
                                String attemptId, String sourceSha, String profileId, String failureCause,
                                String toolSnapshotText, String runnerImage) {

    /**
     * @return the domain view, with empty suite scores for the lookup adapter to calculate
     */
    public GradingJobView toView() {
        return new GradingJobView(executionId, state, result, scoreEarned, scoreMax, gradingConfig, null,
                createdAt, claimedAt, completedAt, attemptId, sourceSha, profileId, failureCause,
                ToolVersionReader.read(toolSnapshotText), runnerImage);
    }
}
