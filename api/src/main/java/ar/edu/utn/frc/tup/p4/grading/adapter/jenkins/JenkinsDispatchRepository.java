package ar.edu.utn.frc.tup.p4.grading.adapter.jenkins;

import ar.edu.utn.frc.tup.p4.grading.domain.port.TransientDispatchException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;

/**
 * Dispatch records, one row per job in {@code jenkins_dispatches}.
 */
public final class JenkinsDispatchRepository {

    /** Short retry when the dispatch record changed before the lease read. */
    private static final Duration UNKNOWN_LEASE_WAIT = Duration.ofSeconds(5);

    /** JDBC template. */
    private final JdbcTemplate jdbc;

    /**
     * @param jdbcTemplate JDBC template
     */
    public JenkinsDispatchRepository(final JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbcTemplate;
    }

    /**
     * @param jobId grading job
     * @param baseUrl Jenkins base URL, fixed from now on for this job
     * @param jenkinsJob Jenkins job name, fixed from now on for this job
     * @return true when this call created the row, false when it already existed
     */
    public boolean insertIfAbsent(final long jobId, final String baseUrl, final String jenkinsJob) {
        return jdbc.update("INSERT INTO jenkins_dispatches (job_id, base_url, jenkins_job) VALUES (?, ?, ?)"
                + " ON CONFLICT (job_id) DO NOTHING", jobId, baseUrl, jenkinsJob) == 1;
    }

    /**
     * @param jobId grading job
     * @return the stored row, if any
     */
    public Optional<Dispatch> find(final long jobId) {
        return jdbc.query("SELECT base_url, jenkins_job, queue_item_id, build_number FROM jenkins_dispatches"
                + " WHERE job_id = ?", (rs, i) -> new Dispatch(rs.getString("base_url"),
                rs.getString("jenkins_job"), (Long) rs.getObject("queue_item_id"),
                (Integer) rs.getObject("build_number")), jobId).stream().findFirst();
    }

    /**
     * Uses database wall time so a long transaction cannot extend the lease wait.
     *
     * @param jobId grading job
     * @return remaining lease, at least one millisecond; five seconds if the row changed
     */
    public Duration remainingLease(final long jobId) {
        return jdbc.queryForList("SELECT GREATEST(1, CEIL(EXTRACT(EPOCH FROM "
                + "(claimed_at + INTERVAL '5 minutes' - clock_timestamp())) * 1000))::bigint"
                + " FROM jenkins_dispatches WHERE job_id = ? AND queue_item_id IS NULL AND build_number IS NULL",
                Long.class, jobId).stream().findFirst().map(Duration::ofMillis).orElse(UNKNOWN_LEASE_WAIT);
    }

    /**
     * Takes over a claimed but never dispatched row once its lease expired.
     *
     * @param jobId grading job
     * @return true when this call renewed the lease
     */
    public boolean reclaimExpired(final long jobId) {
        return jdbc.update("UPDATE jenkins_dispatches SET claimed_at = CURRENT_TIMESTAMP WHERE job_id = ?"
                + " AND queue_item_id IS NULL AND build_number IS NULL"
                + " AND claimed_at < CURRENT_TIMESTAMP - INTERVAL '5 minutes'", jobId) == 1;
    }

    /**
     * Stores the queue item once; a slower dispatcher never overwrites it.
     *
     * @param jobId grading job
     * @param queueItemId queue item Jenkins answered with
     * @return true when this call stored it, false when one was already there
     */
    public boolean saveQueueItem(final long jobId, final long queueItemId) {
        return jdbc.update("UPDATE jenkins_dispatches SET queue_item_id = ? WHERE job_id = ?"
                + " AND queue_item_id IS NULL", queueItemId, jobId) == 1;
    }

    /**
     * Stores the build number once; a slower dispatcher never overwrites it.
     *
     * @param jobId grading job
     * @param buildNumber build number Jenkins gave the queue item
     */
    public void saveBuildNumber(final long jobId, final int buildNumber) {
        jdbc.update("UPDATE jenkins_dispatches SET build_number = ? WHERE job_id = ? AND build_number IS NULL",
                buildNumber, jobId);
    }

    /**
     * The claim of the dispatch that queued the item; a reclaim renews it.
     *
     * @param jobId grading job
     * @return when the queue item was requested
     * @throws TransientDispatchException when the row is not there (anymore)
     */
    public Instant queuedAt(final long jobId) {
        return jdbc.queryForList("SELECT claimed_at FROM jenkins_dispatches WHERE job_id = ?",
                OffsetDateTime.class, jobId).stream().findFirst().map(OffsetDateTime::toInstant)
                .orElseThrow(() -> new TransientDispatchException(
                        "GradingJob " + jobId + " dispatch record is not readable yet"));
    }

    /**
     * Drops a claim Jenkins never accepted so the next cycle can retry.
     *
     * @param jobId grading job
     */
    public void release(final long jobId) {
        jdbc.update("DELETE FROM jenkins_dispatches WHERE job_id = ?"
                + " AND queue_item_id IS NULL AND build_number IS NULL", jobId);
    }

    /**
     * @param baseUrl Jenkins base URL used at dispatch
     * @param jenkinsJob Jenkins job name used at dispatch
     * @param queueItemId queue item, null until dispatched
     * @param buildNumber build number, null until known
     */
    public record Dispatch(String baseUrl, String jenkinsJob, Long queueItemId, Integer buildNumber) {

        /** @return {@code jenkins:<job>#<build>}, null until the build number is known */
        public String runId() {
            return buildNumber == null ? null : "jenkins:" + jenkinsJob + "#" + buildNumber;
        }
    }
}
