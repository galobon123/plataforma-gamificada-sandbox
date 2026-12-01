package ar.edu.utn.frc.tup.p4.grading.adapter.github;

import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.util.Objects;
import java.util.Optional;

/**
 * Dispatch records, one row per job in {@code github_dispatches}.
 */
final class GitHubDispatchRepository {

    /** Short retry when the dispatch record changed before the lease read. */
    private static final Duration UNKNOWN_LEASE_WAIT = Duration.ofSeconds(5);

    /** JDBC template. */
    private final JdbcTemplate jdbc;

    /**
     * @param jdbcTemplate JDBC template
     */
    GitHubDispatchRepository(final JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbcTemplate;
    }

    /**
     * @param jobId grading job
     * @return true when this call created the row, false when it already existed
     */
    boolean insertIfAbsent(final String jobId) {
        return jdbc.update("INSERT INTO github_dispatches (job_id) VALUES (?) ON CONFLICT (job_id) DO NOTHING",
                jobId) == 1;
    }

    /**
     * @param jobId grading job
     * @return the run id, empty when there is no row or no run id yet
     */
    Optional<String> findRunId(final String jobId) {
        return jdbc.queryForList("SELECT workflow_run_id FROM github_dispatches WHERE job_id = ?",
                String.class, jobId).stream().filter(Objects::nonNull).findFirst();
    }

    /**
     * Uses database wall time so a long transaction cannot extend the lease wait.
     *
     * @param jobId grading job
     * @return remaining lease, at least one millisecond; five seconds if the row changed
     */
    Duration remainingLease(final String jobId) {
        return jdbc.queryForList("SELECT GREATEST(1, CEIL(EXTRACT(EPOCH FROM "
                + "(claimed_at + INTERVAL '5 minutes' - clock_timestamp())) * 1000))::bigint"
                + " FROM github_dispatches WHERE job_id = ? AND workflow_run_id IS NULL",
                Long.class, jobId).stream().findFirst().map(Duration::ofMillis).orElse(UNKNOWN_LEASE_WAIT);
    }

    /**
     * Takes over a claimed but never dispatched row once its lease expired.
     *
     * @param jobId grading job
     * @return true when this call renewed the lease
     */
    boolean reclaimExpired(final String jobId) {
        return jdbc.update("UPDATE github_dispatches SET claimed_at = CURRENT_TIMESTAMP "
                + "WHERE job_id = ? AND workflow_run_id IS NULL "
                + "AND claimed_at < CURRENT_TIMESTAMP - INTERVAL '5 minutes'", jobId) == 1;
    }

    /**
     * Records the run id together with the repository the dispatch went to, so a later
     * cancel reaches that repository even if the destination is edited meanwhile (issue #560).
     *
     * @param jobId grading job
     * @param workflowRunId run id GitHub answered with
     * @param repo repository ({@code owner/name}) the workflow was dispatched on
     */
    void saveRunId(final String jobId, final String workflowRunId, final String repo) {
        jdbc.update("UPDATE github_dispatches SET workflow_run_id = ?, repo = ? WHERE job_id = ?",
                workflowRunId, repo, jobId);
    }

    /**
     * @param jobId grading job
     * @return the repository the job was dispatched on, empty when there is no row or the row
     *         predates the column
     */
    Optional<String> findRepo(final String jobId) {
        return jdbc.queryForList("SELECT repo FROM github_dispatches WHERE job_id = ?",
                String.class, jobId).stream().filter(Objects::nonNull).findFirst();
    }
}
