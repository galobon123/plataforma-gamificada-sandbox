package ar.edu.utn.frc.tup.p4.executions.domain;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Minimal read model of a grading_job row for the public GET
 * (HU-2.1-T4, HU-7.1-T4): never the two tarballs (BYTEA).
 * @param executionId public execution being graded
 * @param state internal state of the machine (V13)
 * @param result normalized result JSON, null until acceptance
 * @param scoreEarned points earned (HU-4.2), null until graded
 * @param scoreMax points available (HU-4.2), null until graded
 * @param gradingConfig JSON of grading_config, null before DISPATCHED
 * @param suiteScores per-suite scores and test counts (HU-8.4-T7)
 * @param createdAt persisted creation instant, null for legacy callers
 * @param claimedAt persisted claim instant, used only to calculate duration
 * @param completedAt persisted closing instant, null until closed
 * @param attemptId student attempt identifier
 * @param sourceSha evaluated source commit
 * @param profileId evaluated profile identifier
 * @param failureCause recorded infrastructure failure cause, null when successful or unclassified
 * @param toolVersion tool version frozen at accept, null for a job accepted before V44 (HU-12.3-T2)
 * @param runnerImageDigest runner image pinned by digest, as stored in {@code runner_image}; null until frozen
 */
@SuppressWarnings("PMD.UnusedAssignment")
public record GradingJobView(UUID executionId, String state, String result,
                             BigDecimal scoreEarned, BigDecimal scoreMax,
                             String gradingConfig, List<SuiteScore> suiteScores,
                             Instant createdAt, Instant claimedAt, Instant completedAt,
                             String attemptId, String sourceSha, String profileId,
                             String failureCause, String toolVersion, String runnerImageDigest) {

    /**
     * Compact constructor ensuring suiteScores is non-null.
     */
    public GradingJobView {
        suiteScores = suiteScores != null ? List.copyOf(suiteScores) : List.of();
    }

    /**
     * @param scores the suite scores calculated for this view
     * @return a copy of this view with those suite scores and every other component unchanged
     */
    public GradingJobView withSuiteScores(final List<SuiteScore> scores) {
        return new GradingJobView(executionId, state, result, scoreEarned, scoreMax, gradingConfig, scores,
                createdAt, claimedAt, completedAt, attemptId, sourceSha, profileId, failureCause, toolVersion,
                runnerImageDigest);
    }

    /**
     * Backward-compatible constructor for views without grading config or suite scores.
     * @param jobExecutionId public execution being graded
     * @param jobState internal state of the machine
     * @param jobResult normalized result JSON
     * @param earned points earned
     * @param max points available
     */
    public GradingJobView(final UUID jobExecutionId, final String jobState, final String jobResult,
                          final BigDecimal earned, final BigDecimal max) {
        this(jobExecutionId, jobState, jobResult, earned, max, null, List.of());
    }

    /**
     * Backward-compatible constructor for views with grading config but without suite scores.
     * @param jobExecutionId public execution being graded
     * @param jobState internal state of the machine
     * @param jobResult normalized result JSON
     * @param earned points earned
     * @param max points available
     * @param config JSON of grading_config
     */
    public GradingJobView(final UUID jobExecutionId, final String jobState, final String jobResult,
                          final BigDecimal earned, final BigDecimal max, final String config) {
        this(jobExecutionId, jobState, jobResult, earned, max, config, List.of());
    }

    /**
     * Preserves the pre-metadata constructor; unknown metadata stays absent.
     * @param id public execution id
     * @param jobState internal state
     * @param jobResult normalized result
     * @param earned earned score
     * @param max maximum score
     * @param config stored grading configuration
     * @param scores computed suite scores
     */
    public GradingJobView(final UUID id, final String jobState, final String jobResult,
                          final BigDecimal earned, final BigDecimal max, final String config,
                          final List<SuiteScore> scores) {
        this(id, jobState, jobResult, earned, max, config, scores, null, null, null, null, null, null, null, null, null);
    }
}
