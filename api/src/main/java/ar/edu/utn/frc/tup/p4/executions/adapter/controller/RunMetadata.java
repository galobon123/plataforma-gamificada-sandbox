package ar.edu.utn.frc.tup.p4.executions.adapter.controller;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;

import java.time.Duration;
import java.time.Instant;

/**
 * The run metadata only a terminal job shows in {@link ExecutionResponse}; not a wire type.
 * @param createdAt persisted creation instant
 * @param completedAt persisted closing instant
 * @param durationMs time spent running
 * @param attemptId student attempt identifier
 * @param sourceSha evaluated source commit
 * @param profileId evaluated profile identifier
 * @param toolVersion tool version frozen at accept
 * @param runnerImageDigest runner image pinned by digest
 */
record RunMetadata(Instant createdAt, Instant completedAt, Long durationMs, String attemptId,
                           String sourceSha, String profileId, String toolVersion,
                           String runnerImageDigest) {

    /** What a job that has not finished shows: none of it. */
    static final RunMetadata ABSENT = new RunMetadata(null, null, null, null, null, null, null, null);

    static RunMetadata of(final GradingJobView job) {
        return new RunMetadata(job.createdAt(), job.completedAt(), durationMs(job), job.attemptId(),
                job.sourceSha(), job.profileId(), job.toolVersion(), job.runnerImageDigest());
    }

    /** Duration excludes queue time and is never inferred when either persisted instant is missing. */
    private static Long durationMs(final GradingJobView job) {
        return job.claimedAt() == null || job.completedAt() == null
                ? null : Duration.between(job.claimedAt(), job.completedAt()).toMillis();
    }
}
