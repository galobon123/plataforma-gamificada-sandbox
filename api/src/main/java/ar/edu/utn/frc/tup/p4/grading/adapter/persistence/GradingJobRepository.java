package ar.edu.utn.frc.tup.p4.grading.adapter.persistence;

import ar.edu.utn.frc.tup.p4.executions.domain.GradingJobView;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for {@link GradingJobEntity}. Following the
 * naming of the spec (HU-2.1-T3), the repository that carries the query is
 * called {@code GradingJobRepository}; the {@code SpringData*} prefix of the
 * executions module is not needed yet, because there is no domain port in
 * front of it — the callers live in this same adapter layer.
 */
// Left: the repeated @Param names ("jobId", "runId"...). The state literals are constants below.
@SuppressWarnings("PMD.AvoidDuplicateLiterals")
public interface GradingJobRepository extends JpaRepository<GradingJobEntity, Long> {

    /** Quoted {@code grading_job.state} literals; {@code GradingJobStateLiteralsTest} pins them to the enum. */
    String STATE_PENDING = "'PENDING'";

    /** See {@link #STATE_PENDING}. */
    String STATE_DISPATCHED = "'DISPATCHED'";

    /** See {@link #STATE_PENDING}. */
    String STATE_RUNNING = "'RUNNING'";

    /** See {@link #STATE_PENDING}. */
    String STATE_COMPLETED = "'COMPLETED'";

    /** See {@link #STATE_PENDING}. */
    String STATE_INFRA_FAILED = "'INFRA_FAILED'";

    /** See {@link #STATE_PENDING}. */
    String STATE_TIMED_OUT = "'TIMED_OUT'";

    /** The states a job never leaves; the retention sweep only touches these. */
    String TERMINAL_STATES = "(" + STATE_COMPLETED + ", " + STATE_INFRA_FAILED + ", " + STATE_TIMED_OUT + ")";

    /** Claim filter: skips a job parked until next_retry_at (#422). */
    String NOT_PARKED = "AND (next_retry_at IS NULL OR next_retry_at <= CURRENT_TIMESTAMP) ";

    /**
     * Parks the job for :waitMillis from now on the database clock (#422);
     * clock_timestamp, not the transaction start, so a slow dispatch keeps it.
     */
    String PARK = "next_retry_at = clock_timestamp() + :waitMillis * INTERVAL '1 millisecond' ";

    /** Lists summaries after applying organization scope in SQL.
     * @param organizationId organization scope
     * @param attemptId exact attempt identifier
     * @param limit bounded page size
     * @param offset long offset for the requested page
     * @return normal jobs in deterministic reverse chronological order
     */
    @Query(value = "SELECT execution_id AS executionId, state, result ->> 'status' AS agentStatus, "
            + "score_earned AS scoreEarned, score_max AS scoreMax, created_at AS createdAt, "
            + "completed_at AS completedAt, source_sha AS sourceSha, profile_id AS profileId "
            + "FROM grading_job WHERE organization_id = :organizationId AND attempt_id = :attemptId "
            + "AND NOT is_dry_run ORDER BY created_at DESC, job_id DESC LIMIT :limit OFFSET :offset",
            nativeQuery = true)
    List<GradingJobSummaryRow> findSummariesByOrganizationAndAttemptId(@Param("organizationId") UUID organizationId,
            @Param("attemptId") String attemptId, @Param("limit") int limit, @Param("offset") long offset);

    /** Counts summaries only inside the organization.
     * @param organizationId organization scope
     * @param attemptId exact attempt identifier
     * @return number of normal jobs for this attempt
     */
    @Query(value = "SELECT count(*) FROM grading_job WHERE organization_id = :organizationId "
            + "AND attempt_id = :attemptId AND NOT is_dry_run", nativeQuery = true)
    long countNormalJobsByOrganizationAndAttemptId(@Param("organizationId") UUID organizationId,
                                                    @Param("attemptId") String attemptId);

    /**
     * Atomic acceptance of the result (HU-2.1-T3). One UPDATE, one winner:
     * the WHERE guards the job id, the RUNNING state and the run that
     * claimed it, so a second attempt — or a result from a run that never
     * claimed the job — matches zero rows and the caller rejects it (CA3,
     * CA4). The DB does the comparing, not the JVM: two transactions
     * cannot both see RUNNING and both write.
     *
     * <p>{@code completed_at} goes in the same statement (V13), because this
     * UPDATE is the only transition the spec ties to that column.
     * {@code updated_at} is stamped with the database clock in every UPDATE
     * of this repository (issue #462): the column is the last touch, not a
     * second {@code created_at}.</p>
     *
     * @param jobId the job being accepted
     * @param runId the run that claimed the job; must still be the owner
     * @param resultJson normalized result JSON to store as {@code result}
     * @param scoreEarned points earned by the submission
     * @param scoreMax total points available
     * @param completedAt instant the result was accepted
     * @return 1 when this call won the acceptance, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET state = " + STATE_COMPLETED + ", "
            + "result = CAST(:result AS jsonb), "
            + "score_earned = :scoreEarned, score_max = :scoreMax, "
            + "completed_at = :completedAt, updated_at = now() "
            + "WHERE job_id = :jobId AND state = " + STATE_RUNNING + " AND claimed_run_id = :runId",
            nativeQuery = true)
    int acceptResult(@Param("jobId") long jobId,
                     @Param("runId") String runId,
                     @Param("result") String resultJson,
                     @Param("scoreEarned") BigDecimal scoreEarned,
                     @Param("scoreMax") BigDecimal scoreMax,
                     @Param("completedAt") Instant completedAt);

    /**
     * The job of the new path linked to a public execution (HU-2.1-T4).
     * The canonical constructor expression also selects only public result and metadata
     * columns, leaving suite scores empty for the lookup adapter to calculate: G05 polls this endpoint every three seconds and the entity
     * carries both tarballs as BYTEA. Dry-runs are not served by
     * {@code GET /executions/{id}}, so they are filtered out here (HU-9.2-T1).
     * @param executionId public execution being graded
     * @return the lightweight view of that job, empty for a historical execution without a job
     */
    default Optional<GradingJobView> findByExecutionId(final UUID executionId) {
        return findViewRowByExecutionId(executionId).map(GradingJobViewRow::toView);
    }

    /** Reads the public execution view only inside the organization.
     * @param executionId public execution being graded
     * @param organizationId organization scope
     * @return lightweight job view, if present
     */
    default Optional<GradingJobView> findByExecutionIdAndOrganizationId(final UUID executionId,
                                                                        final UUID organizationId) {
        return findViewRowByExecutionIdAndOrganizationId(executionId, organizationId).map(GradingJobViewRow::toView);
    }

    /** The same read as {@link #findByExecutionIdAndOrganizationId}, in the persistence shape.
     * @param executionId public execution being graded
     * @param organizationId organization scope
     * @return the row, if present
     */
    @Query("SELECT new ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobViewRow("
            + "e.executionId, e.state, e.result, e.scoreEarned, e.scoreMax, e.gradingConfig, "
            + "e.createdAt, e.claimedAt, e.completedAt, e.attemptId, e.sourceSha, e.profileId, e.failureCause, "
            + "cast(e.frozenTool as string), e.runnerImage) "
            + "FROM GradingJobEntity e WHERE e.executionId = :executionId AND e.organizationId = :organizationId "
            + "AND e.dryRun = false")
    Optional<GradingJobViewRow> findViewRowByExecutionIdAndOrganizationId(@Param("executionId") UUID executionId,
            @Param("organizationId") UUID organizationId);

    /**
     * The same read as {@link #findByExecutionId}, in the persistence shape: the tool snapshot comes as text
     * (never parsed into its record) and only the version is picked out of it, in the same single query.
     * @param executionId public execution being graded
     * @return the row, empty for a historical execution without a job
     */
    @Query("SELECT new ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobViewRow("
            + "e.executionId, e.state, e.result, e.scoreEarned, e.scoreMax, e.gradingConfig, "
            + "e.createdAt, e.claimedAt, e.completedAt, e.attemptId, e.sourceSha, e.profileId, e.failureCause, "
            + "cast(e.frozenTool as string), e.runnerImage) "
            + "FROM GradingJobEntity e WHERE e.executionId = :executionId AND e.dryRun = false")
    Optional<GradingJobViewRow> findViewRowByExecutionId(@Param("executionId") UUID executionId);

    /**
     * The columns the manifest of a job needs, snapshot included, in one read (HU-3.1-T3, Issue #396,
     * HU-12.3-T2). A native projection, so both BYTEA tarballs stay out of the SELECT and the JSON columns
     * arrive as text.
     * @param jobId the job whose manifest is being built
     * @return the manifest columns, empty when no job has that id
     */
    @Query(value = "SELECT job_id AS jobId, profile_id AS profileId, tests_path AS testsPath, "
            + "CAST(grading_config AS text) AS gradingConfig, runner_image AS runnerImage, "
            + "CAST(tool_snapshot AS text) AS toolSnapshot, "
            + "CAST(component_tool_snapshots AS text) AS componentToolSnapshots FROM grading_job WHERE job_id = :jobId",
            nativeQuery = true)
    Optional<ManifestRow> findManifestRow(@Param("jobId") long jobId);

    /**
     * The tool snapshot frozen on a job at accept (HU-12.3-T2), read by the pending step only for the job it
     * processes, so a damaged one never breaks the listing of the batch.
     * @param jobId the job being processed
     * @return the snapshot as JSON text, empty for a legacy row or an unknown job
     */
    @Query(value = "SELECT CAST(tool_snapshot AS text) FROM grading_job WHERE job_id = :jobId", nativeQuery = true)
    Optional<String> findToolSnapshotJson(@Param("jobId") long jobId);

    /**
     * Freezes the catalog data of a legacy job (accepted before V44) at its first claim, image and snapshot
     * in one statement so a racing claim can never leave them mismatched, and aligns executor_kind with the
     * pipeline target (Issue #396, HU-12.3-T2). A job that already has an image or a snapshot is not touched.
     * @param jobId internal job id
     * @param runnerImage pinned runner image reference, the image of the snapshot
     * @param toolSnapshot the snapshot as JSON text, read from the same catalog read as the image
     * @return rows affected: 1 when this call froze the job, 0 when it was already frozen
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET runner_image = :runnerImage, "
            + "tool_snapshot = CAST(:toolSnapshot AS jsonb), "
            + "executor_kind = COALESCE(executor_kind, (SELECT kind FROM pipeline_target WHERE id = grading_job.pipeline_target_id)), "
            + "updated_at = now() "
            + "WHERE job_id = :jobId AND runner_image IS NULL AND tool_snapshot IS NULL", nativeQuery = true)
    int freezeLegacyTool(@Param("jobId") long jobId, @Param("runnerImage") String runnerImage,
                         @Param("toolSnapshot") String toolSnapshot);
    /**
     * Claims the oldest PENDING jobs, FIFO (HU-2.3-T2). Rows locked by
     * another transaction are skipped; the lock lasts until the caller's
     * transaction ends. Never the tarballs: the entity carries them.
     * @param batchSize maximum number of rows
     * @return job and execution ids ordered by job id ascending
     */
    @Query(value = "SELECT job_id AS jobId, execution_id AS executionId, source_repo AS sourceRepo, "
            + "source_sha AS sourceSha, tests_repo AS testsRepo, tests_sha AS testsSha, "
            + "tests_path AS testsPath, retry_count AS retryCount, "
            + "dispatch_retry_count AS dispatchRetryCount, redispatch_count AS redispatchCount, "
            + "draft_config AS draftConfig, created_at AS createdAt, profile_id AS profileId, "
            + "organization_id AS organizationId, tool_snapshot IS NOT NULL AS hasToolSnapshot, "
            + "CAST(component_stacks AS text) AS componentStacks "
            + "FROM grading_job WHERE state = " + STATE_PENDING + " " + NOT_PARKED
            + "AND EXISTS (SELECT 1 FROM organization_status organization "
            + "WHERE organization.organization_id = grading_job.organization_id AND organization.status = 'ACTIVE') "
            + "ORDER BY job_id LIMIT :batchSize FOR UPDATE SKIP LOCKED", nativeQuery = true)
    List<PendingJobRow> claimPendingOrderedByJobId(@Param("batchSize") int batchSize);

    /**
     * Claims one PENDING job by id and listed attempt counters (issues #259
     * and #422), locked like {@link #claimPendingOrderedByJobId}.
     * @param jobId the job to claim
     * @param retryCount the retry_count seen when the job was listed
     * @param dispatchRetryCount the dispatch_retry_count seen in the listing
     * @return the row, or empty when changed, not PENDING, parked or locked
     */
    @Query(value = "SELECT job_id AS jobId, execution_id AS executionId, source_repo AS sourceRepo, "
            + "source_sha AS sourceSha, tests_repo AS testsRepo, tests_sha AS testsSha, "
            + "tests_path AS testsPath, retry_count AS retryCount, "
            + "dispatch_retry_count AS dispatchRetryCount, redispatch_count AS redispatchCount, "
            + "draft_config AS draftConfig, created_at AS createdAt, profile_id AS profileId, "
            + "organization_id AS organizationId, tool_snapshot IS NOT NULL AS hasToolSnapshot, "
            + "CAST(component_stacks AS text) AS componentStacks "
            + "FROM grading_job WHERE job_id = :jobId AND state = " + STATE_PENDING + " "
            + "AND retry_count = :retryCount AND dispatch_retry_count = :dispatchRetryCount " + NOT_PARKED
            + "AND EXISTS (SELECT 1 FROM organization_status organization "
            + "WHERE organization.organization_id = grading_job.organization_id AND organization.status = 'ACTIVE') "
            + "FOR UPDATE SKIP LOCKED", nativeQuery = true)
    Optional<PendingJobRow> claimPendingByJobId(@Param("jobId") long jobId,
                                                @Param("retryCount") int retryCount,
                                                @Param("dispatchRetryCount") int dispatchRetryCount);

    /**
     * Reads the oldest DISPATCHED jobs that have timed out waiting for a
     * manifest (HU-2.4-T1). A candidate list, not a claim: no
     * {@code FOR UPDATE SKIP LOCKED}, because the watchdog runs without an
     * outer transaction (each timeout commits before the CI cancel) and the
     * lock would end with this SELECT. Overlapping replicas may list the same
     * rows; the guarded UPDATE of {@link #markInfraFailedFromDispatched} is
     * the arbiter, so only one of them transitions each job (#463).
     * @param threshold instant before which dispatched jobs are considered stale
     * @param batchSize maximum number of rows
     * @return job and execution ids ordered by job id ascending
     */
    @Query(value = "SELECT job_id AS jobId, execution_id AS executionId, dispatched_at AS dispatchedAt, "
            + "executor_kind AS executorKind, redispatch_count AS redispatchCount "
            + "FROM grading_job WHERE state = " + STATE_DISPATCHED + " AND dispatched_at < :threshold "
            + "ORDER BY job_id LIMIT :batchSize", nativeQuery = true)
    List<DispatchedJobRow> findStaleDispatched(@Param("threshold") Instant threshold,
                                              @Param("batchSize") int batchSize);

    /**
     * Finds running jobs that have exceeded their timeout limit plus margin (HU-2.4-T2).
     * The limit is the {@code run_budget_sec} written at claim time when the job has one (a per-component
     * job runs its containers one after another, #747), otherwise the configured {@code timeoutSec}.
     * A {@code timeoutSec} that is not a plain integer is skipped, so one malformed row falls back
     * to the profile default instead of failing the whole sweep.
     *
     * @param now current instant
     * @param marginSeconds safety margin in seconds
     * @param limit maximum number of rows
     * @return list of stale running job projections
     */
    @Query(value = "SELECT j.job_id AS jobId, j.execution_id AS executionId, j.claimed_at AS claimedAt, "
            + "j.executor_kind AS executorKind, j.infra_retry_count AS infraRetryCount "
            + "FROM grading_job j LEFT JOIN grading_profile p ON p.id = j.profile_id "
            + "WHERE j.state = " + STATE_RUNNING + " AND j.claimed_at IS NOT NULL "
            + "AND j.claimed_at + ("
            + "COALESCE(j.run_budget_sec, "
            + "CAST(COALESCE(SUBSTRING(j.grading_config->'limits'->>'timeoutSec' FROM '^[0-9]{1,9}$'), "
            + "SUBSTRING(j.grading_config->>'timeoutSec' FROM '^[0-9]{1,9}$'), "
            + "CAST(p.default_timeout_sec AS text), '120') AS integer)) + :marginSeconds"
            + ") * INTERVAL '1 second' < :now "
            + "ORDER BY j.job_id LIMIT :limit", nativeQuery = true)
    List<RunningJobRow> findStaleRunning(@Param("now") Instant now,
                                        @Param("marginSeconds") int marginSeconds,
                                        @Param("limit") int limit);

    /**
     * Atomic PENDING to DISPATCHED (HU-2.3-T3, HU-10.2-T2). Same pattern as
     * {@link #acceptResult}: the WHERE keeps the state guard, so a job that
     * already left PENDING matches zero rows and nothing is overwritten.
     * The {@code executor_kind} follows the destination row, the source of
     * truth for where the job went.
     * @param jobId the job being dispatched
     * @param sourceTarball the student source tarball
     * @param testsTarball the private tests tarball
     * @param gradingConfig the validated grading.yml as JSON
     * @param componentToolSnapshots catalog data frozen per component id (#725 PR-5b), possibly null
     * @param pipelineTargetId the execution destination of the dispatch
     * @param workflowRunId the CI run id, possibly null
     * @param dispatchedAt instant of the dispatch
     * @return 1 when this call won the write, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET state = " + STATE_DISPATCHED + ", "
            + "source_tarball = :sourceTarball, tests_tarball = :testsTarball, "
            + "grading_config = CAST(:gradingConfig AS jsonb), "
            + "component_tool_snapshots = CAST(:componentToolSnapshots AS jsonb), "
            + "pipeline_target_id = :pipelineTargetId, "
            + "executor_kind = (SELECT kind FROM pipeline_target WHERE id = :pipelineTargetId), "
            + "workflow_run_id = :workflowRunId, "
            + "dispatched_at = :dispatchedAt, updated_at = now() "
            + "WHERE job_id = :jobId AND state = " + STATE_PENDING, nativeQuery = true)
    int markDispatched(@Param("jobId") long jobId,
                       @Param("sourceTarball") byte[] sourceTarball,
                       @Param("testsTarball") byte[] testsTarball,
                       @Param("gradingConfig") String gradingConfig,
                       @Param("componentToolSnapshots") String componentToolSnapshots,
                       @Param("pipelineTargetId") long pipelineTargetId,
                       @Param("workflowRunId") String workflowRunId,
                       @Param("dispatchedAt") Instant dispatchedAt);

    /**
     * Atomic PENDING to INFRA_FAILED (HU-2.3-T3), guarded like
     * {@link #markDispatched}.
     * @param jobId the job being given up
     * @param completedAt instant the job was given up
     * @param failureCause recorded cause of the failure
     * @param failureDetail short failure detail, or null
     * @return 1 when this call won the write, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET state = " + STATE_INFRA_FAILED + ", completed_at = :completedAt, "
            + "failure_cause = :failureCause, failure_detail = :failureDetail, updated_at = now() "
            + "WHERE job_id = :jobId AND state = " + STATE_PENDING, nativeQuery = true)
    int markInfraFailed(@Param("jobId") long jobId, @Param("completedAt") Instant completedAt,
                        @Param("failureCause") String failureCause, @Param("failureDetail") String failureDetail);

    /**
     * Backward-compatible overload without a failure detail.
     * @param jobId the job being given up
     * @param completedAt instant the job was given up
     * @param failureCause recorded cause of the failure
     * @return 1 when this call won the write, 0 when nothing matched
     */
    default int markInfraFailed(long jobId, Instant completedAt, String failureCause) {
        return markInfraFailed(jobId, completedAt, failureCause, null);
    }

    /**
     * Backward-compatible overload without explicit failure cause.
     * @param jobId the job being given up
     * @param completedAt instant the job was given up
     * @return 1 when this call won the write, 0 when nothing matched
     */
    default int markInfraFailed(long jobId, Instant completedAt) {
        return markInfraFailed(jobId, completedAt, null);
    }

    /**
     * Atomic DISPATCHED to INFRA_FAILED (HU-2.4-T1), guarded like
     * {@link #markInfraFailed}.
     * @param jobId the job being given up
     * @param completedAt instant the job was given up
     * @param failureCause recorded cause of the failure
     * @param failureDetail short failure detail, or null
     * @return 1 when this call won the write, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET state = " + STATE_INFRA_FAILED + ", completed_at = :completedAt, "
            + "failure_cause = :failureCause, failure_detail = :failureDetail, updated_at = now() "
            + "WHERE job_id = :jobId AND state = " + STATE_DISPATCHED, nativeQuery = true)
    int markInfraFailedFromDispatched(@Param("jobId") long jobId, @Param("completedAt") Instant completedAt,
                                     @Param("failureCause") String failureCause,
                                     @Param("failureDetail") String failureDetail);

    /**
     * Backward-compatible overload without a failure detail.
     * @param jobId the job being given up
     * @param completedAt instant the job was given up
     * @param failureCause recorded cause of the failure
     * @return 1 when this call won the write, 0 when nothing matched
     */
    default int markInfraFailedFromDispatched(long jobId, Instant completedAt, String failureCause) {
        return markInfraFailedFromDispatched(jobId, completedAt, failureCause, null);
    }

    /**
     * Backward-compatible overload without explicit failure cause.
     * @param jobId the job being given up
     * @param completedAt instant the job was given up
     * @return 1 when this call won the write, 0 when nothing matched
     */
    default int markInfraFailedFromDispatched(long jobId, Instant completedAt) {
        return markInfraFailedFromDispatched(jobId, completedAt, null);
    }

    /**
     * Atomic DISPATCHED to PENDING for the one switch to the other CI
     * (HU-5.6-T8). The WHERE keeps the state guard and {@code redispatch_count = 0},
     * so a job switches once in total and a late loser matches zero rows. The
     * receipt of the abandoned run is cleared; {@code pipeline_target_id} and
     * {@code executor_kind} stay until the next dispatch overwrites them.
     * @param jobId the job being sent back to PENDING
     * @return 1 when this call won the write, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET state = " + STATE_PENDING + ", "
            + "redispatch_count = redispatch_count + 1, dispatch_retry_count = 0, next_retry_at = NULL, "
            + "workflow_run_id = NULL, dispatched_at = NULL, updated_at = now() "
            + "WHERE job_id = :jobId AND state = " + STATE_DISPATCHED + " AND redispatch_count = 0",
            nativeQuery = true)
    int redispatchFromDispatched(@Param("jobId") long jobId);

    /**
     * Counts the one switch to the other CI of a job that is still PENDING
     * because its dispatch retries ran out (HU-5.6-T8), and resets those retries.
     * Guarded like {@link #redispatchFromDispatched}.
     * @param jobId the job whose dispatch retries ran out
     * @return 1 when this call won the write, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET redispatch_count = redispatch_count + 1, "
            + "dispatch_retry_count = 0, next_retry_at = NULL, updated_at = now() "
            + "WHERE job_id = :jobId AND state = " + STATE_PENDING + " AND redispatch_count = 0",
            nativeQuery = true)
    int redispatchFromPending(@Param("jobId") long jobId);

    /**
     * Atomic RUNNING to PENDING for the one automatic retry of an {@code INFRA_ERROR} the
     * agent delivered (issue #555). Same guards as {@link #acceptResult} (job, RUNNING,
     * claiming run) plus {@code infra_retry_count = 0}, so a job retries once in total and
     * a second delivery matches zero rows. The claim, the receipt of the abandoned run and
     * the download and dispatch attempts are cleared so the coordinator starts a clean
     * cycle; {@code redispatch_count} stays, so the retry does not change CI.
     * @param jobId the job whose delivered result is an {@code INFRA_ERROR}
     * @param runId the run that claimed the job and delivered the result
     * @return 1 when this call won the requeue, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET state = " + STATE_PENDING + ", "
            + "infra_retry_count = infra_retry_count + 1, retry_count = 0, dispatch_retry_count = 0, "
            + "next_retry_at = NULL, claimed_run_id = NULL, claimed_run_attempt = NULL, claimed_at = NULL, "
            + "run_budget_sec = NULL, "
            + "workflow_run_id = NULL, dispatched_at = NULL, updated_at = now() "
            + "WHERE job_id = :jobId AND state = " + STATE_RUNNING + " AND claimed_run_id = :runId "
            + "AND infra_retry_count = 0", nativeQuery = true)
    int retryInfraError(@Param("jobId") long jobId, @Param("runId") String runId);

    /**
     * The explicit re-run of an execution that ended in INTERNAL_ERROR (issue #555), in one
     * statement: the job of a real submission goes back to PENDING and its execution back to QUEUED.
     * The WHERE reads the execution status in the same snapshot, so a concurrent call matches zero
     * rows once the first one commits (it waits on the row lock and re-evaluates). The attempt, the
     * shas, the tests and {@code grading_config} are untouched; the result, score, claim, receipt,
     * tarballs, retention deadline and every attempt counter go back to the start of a fresh run, and
     * {@code regrade_count} is the run number of the next {@code ExecutionCompleted} event.
     * @param executionId the public execution to re-run
     * @return 1 when this call won the re-run, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "WITH reset AS (UPDATE grading_job SET state = " + STATE_PENDING + ", "
            + "regrade_count = regrade_count + 1, infra_retry_count = 0, retry_count = 0, "
            + "dispatch_retry_count = 0, redispatch_count = 0, next_retry_at = NULL, "
            + "result = NULL, score_earned = NULL, score_max = NULL, failure_cause = NULL, failure_detail = NULL, "
            + "claimed_run_id = NULL, claimed_run_attempt = NULL, claimed_at = NULL, "
            + "run_budget_sec = NULL, completed_at = NULL, "
            + "workflow_run_id = NULL, dispatched_at = NULL, retention_until = NULL, "
            + "source_tarball = NULL, tests_tarball = NULL, updated_at = now() "
            + "WHERE execution_id = :executionId AND NOT is_dry_run "
            + "AND state IN (" + STATE_COMPLETED + ", " + STATE_INFRA_FAILED + ", " + STATE_TIMED_OUT + ") "
            + "AND (failure_cause IS NULL OR failure_cause NOT IN ('invalid_grading_config', 'download_rejected')) "
            + "AND EXISTS (SELECT 1 FROM executions e WHERE e.id = grading_job.execution_id "
            + "AND e.status = 'INTERNAL_ERROR') RETURNING execution_id) "
            + "UPDATE executions SET status = 'QUEUED', updated_at = now() "
            + "WHERE id IN (SELECT execution_id FROM reset)", nativeQuery = true)
    int regradeInternalError(@Param("executionId") UUID executionId);

    /**
     * @param executionId the public execution
     * @return true when a job of a real submission, not a dry-run, exists for it
     */
    boolean existsByExecutionIdAndDryRunFalse(UUID executionId);

    /**
     * Reads the recorded failure cause of an execution's job (HU-12.1-T2).
     * @param executionId the public execution id
     * @return the failure cause, or empty when no job or not set
     */
    @Query("SELECT j.failureCause FROM GradingJobEntity j WHERE j.executionId = :executionId AND j.dryRun = false")
    Optional<String> findFailureCauseByExecutionId(@Param("executionId") UUID executionId);

    /**
     * Atomic RUNNING to PENDING for the single automatic retry when a running job
     * times out without delivering a result. Guarded by {@code state = 'RUNNING'}
     * and {@code infra_retry_count = 0} so a job retries once in total and races
     * with result acceptance or another watchdog replica safely lose.
     * @param jobId the job that timed out while RUNNING
     * @return 1 when this call won the requeue, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET state = " + STATE_PENDING + ", "
            + "infra_retry_count = infra_retry_count + 1, retry_count = 0, dispatch_retry_count = 0, "
            + "next_retry_at = NULL, claimed_run_id = NULL, claimed_run_attempt = NULL, claimed_at = NULL, "
            + "run_budget_sec = NULL, "
            + "workflow_run_id = NULL, dispatched_at = NULL, updated_at = now() "
            + "WHERE job_id = :jobId AND state = " + STATE_RUNNING + " AND infra_retry_count = 0", nativeQuery = true)
    int retryFromRunning(@Param("jobId") long jobId);

    /**
     * Atomic RUNNING to TIMED_OUT (HU-2.4-T2), guarded like
     * {@link #markInfraFailedFromDispatched}.
     * @param jobId the job that timed out
     * @param completedAt instant the timeout occurred
     * @param failureCause recorded cause of the timeout
     * @return 1 when this call won the write, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET state = " + STATE_TIMED_OUT + ", completed_at = :completedAt, "
            + "failure_cause = :failureCause, updated_at = now() "
            + "WHERE job_id = :jobId AND state = " + STATE_RUNNING, nativeQuery = true)
    int markTimedOutFromRunning(@Param("jobId") long jobId, @Param("completedAt") Instant completedAt,
                               @Param("failureCause") String failureCause);

    /**
     * Backward-compatible overload without explicit failure cause.
     * @param jobId the job that timed out
     * @param completedAt instant the timeout occurred
     * @return 1 when this call won the write, 0 when nothing matched
     */
    default int markTimedOutFromRunning(long jobId, Instant completedAt) {
        return markTimedOutFromRunning(jobId, completedAt, null);
    }

    /**
     * Atomic retry_count + 1 while the job is still PENDING (HU-2.3-T3),
     * guarded like {@link #markDispatched}; parks the job (#422).
     * @param jobId the job that failed a download
     * @param waitMillis how long the job stays parked, in milliseconds
     * @return 1 when this call won the write, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET retry_count = retry_count + 1, updated_at = now(), " + PARK
            + "WHERE job_id = :jobId AND state = " + STATE_PENDING, nativeQuery = true)
    int incrementRetryCount(@Param("jobId") long jobId, @Param("waitMillis") long waitMillis);

    /**
     * Atomic dispatch_retry_count + 1 while the job is still PENDING, guarded
     * and parked like {@link #incrementRetryCount} (issue #422).
     * @param jobId the job whose dispatch failed transiently
     * @param waitMillis how long the job stays parked, in milliseconds
     * @return 1 when this call won the write, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET dispatch_retry_count = dispatch_retry_count + 1, updated_at = now(), " + PARK
            + "WHERE job_id = :jobId AND state = " + STATE_PENDING, nativeQuery = true)
    int incrementDispatchRetryCount(@Param("jobId") long jobId, @Param("waitMillis") long waitMillis);

    /**
     * Parks a PENDING job until the wait is over without incrementing
     * retry counters: a dispatch in progress (#440) or no pipeline target (#545).
     * @param jobId the job to park
     * @param waitMillis how long the job stays parked, in milliseconds
     * @return 1 when this call won the write, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET updated_at = now(), " + PARK
            + "WHERE job_id = :jobId AND state = " + STATE_PENDING, nativeQuery = true)
    int parkPendingJob(@Param("jobId") long jobId, @Param("waitMillis") long waitMillis);

    /**
     * Reads the terminal jobs still missing their retention deadline
     * (HU-1.2-T6), oldest first. The anchor is the first instant the job
     * became final — {@code completed_at}, or the latest lifecycle mark when a
     * historical row predates that column — so the sweep computes the deadline
     * from it. Only the two columns the sweep needs leave the database.
     *
     * <p>{@code FOR UPDATE SKIP LOCKED} (same pattern as
     * {@link #claimPendingOrderedByJobId}): when the service runs several
     * replicas, each sweep only locks its own batch, so replicas never fight
     * over the same rows. The guarded stamp in {@link #markRetentionUntil} is
     * still the final arbiter once a row is read.</p>
     *
     * @param batchSize maximum number of rows
     * @return job id and retention anchor, ordered by job id ascending
     */
    @Query(value = "SELECT job_id AS jobId, "
            + "COALESCE(completed_at, claimed_at, dispatched_at, created_at) AS anchorAt "
            + "FROM grading_job "
            + "WHERE state IN " + TERMINAL_STATES + " AND retention_until IS NULL "
            + "ORDER BY job_id LIMIT :batchSize FOR UPDATE SKIP LOCKED", nativeQuery = true)
    List<RetentionAnchorRow> findTerminalForRetentionBackfill(@Param("batchSize") int batchSize);

    /**
     * Stamps the retention deadline on one terminal job (HU-1.2-T6). The WHERE
     * re-guards the state and the null deadline, so two sweeps cannot both
     * write and a job that somehow left terminal matches zero rows.
     *
     * @param jobId the terminal job being stamped
     * @param retentionUntil instant from which the row becomes purgeable
     * @return 1 when this call won the stamp, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET retention_until = :retentionUntil, updated_at = now() "
            + "WHERE job_id = :jobId AND retention_until IS NULL "
            + "AND state IN " + TERMINAL_STATES, nativeQuery = true)
    int markRetentionUntil(@Param("jobId") long jobId, @Param("retentionUntil") Instant retentionUntil);

    /**
     * Purges the tarballs of the terminal jobs whose window already closed
     * (HU-1.2-T6). One bulk UPDATE bounded by the batch size: the row and its
     * result stay, only the two BYTEA columns go back to NULL. The deadline
     * lives in {@code retention_until}, so each pair is released at most once.
     * The candidate predicate appears once, inside the CTE.
     *
     * <p>The CTE re-guards the terminal states as defense in depth: if a
     * {@code retention_until} were ever written on a non-terminal row by
     * mistake, this UPDATE refuses to touch its tarballs. Under READ COMMITTED
     * the UPDATE re-evaluates the WHERE on rows a concurrent sweep already
     * purged — the tarballs are NULL by then — so overlapping replicas release
     * each pair exactly once; no lock on the read is needed.</p>
     *
     * @param now instant the sweep runs
     * @param batchSize maximum number of rows purged per sweep
     * @return number of rows whose tarballs were released
     */
    @Modifying
    @Transactional
    @Query(value = "WITH candidates AS ("
            + "SELECT job_id FROM grading_job "
            + "WHERE retention_until < :now "
            + "AND state IN " + TERMINAL_STATES + " "
            + "AND (source_tarball IS NOT NULL OR tests_tarball IS NOT NULL) "
            + "ORDER BY job_id LIMIT :batchSize) "
            + "UPDATE grading_job SET source_tarball = NULL, tests_tarball = NULL, updated_at = now() "
            + "WHERE job_id IN (SELECT job_id FROM candidates)", nativeQuery = true)
    int expireTarballs(@Param("now") Instant now, @Param("batchSize") int batchSize);

    /**
     * Tries to acquire the transaction-scoped Postgres advisory lock that
     * serializes the retention sweep across replicas (issue #568). Uses
     * {@code pg_try_advisory_xact_lock} — the transaction-level counterpart of
     * {@code pg_try_advisory_lock} — so a replica that loses the lock skips the
     * batch immediately without blocking, and the winning replica releases the
     * lock automatically on commit or rollback without leaking a session lock
     * into the connection pool.
     *
     * @param lockKey fixed advisory lock key for the retention sweep
     * @return {@code true} if the lock was acquired by this transaction, {@code false} otherwise
     */
    @Query(value = "SELECT pg_try_advisory_xact_lock(:lockKey)", nativeQuery = true)
    boolean tryAcquireRetentionLock(@Param("lockKey") long lockKey);

    /**
     * What the result delivery needs of a job (HU-2.3-T4): its state, the
     * claiming run and the stored config, never the tarballs.
     * @param jobId the job receiving a result
     * @return the three columns, empty when the job does not exist
     */
    @Query(value = "SELECT state AS state, claimed_run_id AS claimedRunId, "
            + "CAST(grading_config AS text) AS gradingConfig, "
+ "created_at AS createdAt, claimed_at AS claimedAt, executor_kind AS executorKind, infra_retry_count AS infraRetryCount "
            + "FROM grading_job WHERE job_id = :jobId", nativeQuery = true)
    Optional<ReceivedJobRow> findReceivedJob(@Param("jobId") long jobId);

    /**
     * Atomic DISPATCHED to RUNNING (HU-3.1-T2, HU-5.3-T4). Same pattern as
     * {@link #markDispatched}: the WHERE keeps the state guard and verifies that
     * the claiming run matches the workflow run recorded at dispatch, so of two
     * simultaneous claims only one matches. Issue #567: a null workflow_run_id is
     * claimable only by a job dispatched to a JENKINS target and only by a Jenkins
     * run id ({@code jenkins:...}), because Jenkins never reports a run id at
     * dispatch. A job of any other kind without a recorded run id (GitHub Actions
     * answered 2xx without the id) is not claimable by any run: it stays DISPATCHED
     * until the DISPATCHED watchdog re-dispatches it or marks it failed. Under READ COMMITTED the loser blocks on the row lock,
     * re-evaluates the WHERE on the committed RUNNING row and gets zero.
     * A job in any other state or claimed by a non-matching run also matches zero rows.
     * HU-5.6-T8: once a job was switched to the other CI ({@code redispatch_count > 0}) a Jenkins run id
     * ({@code jenkins:...}) claims only a job dispatched to a JENKINS target and any other run id only a job
     * dispatched to another kind, so a late run of the original CI cannot win while the new dispatch has
     * no run id yet. Jobs never switched keep the previous rule.
     * @param jobId the job being claimed
     * @param runId the claiming run
     * @param runAttempt the claiming run attempt, stored but never compared
     * @param claimedAt instant of the claim
     * @param runBudgetSec seconds the run may take, stored for the RUNNING watchdog; null keeps the configured timeout
     * @return 1 when this call won the claim, 0 when nothing matched
     */
    @Modifying
    @Transactional
    @Query(value = "UPDATE grading_job SET state = " + STATE_RUNNING + ", "
            + "claimed_run_id = :runId, claimed_run_attempt = :runAttempt, "
            + "claimed_at = :claimedAt, run_budget_sec = CAST(:runBudgetSec AS integer), updated_at = now() "
            + "WHERE job_id = :jobId AND state = " + STATE_DISPATCHED + " "
            + "AND (workflow_run_id = :runId OR (workflow_run_id IS NULL "
            + "AND executor_kind = 'JENKINS' AND :runId LIKE 'jenkins:%')) "
            + "AND (redispatch_count = 0 OR (executor_kind = 'JENKINS') = (:runId LIKE 'jenkins:%'))",
            nativeQuery = true)
    int claimDispatched(@Param("jobId") long jobId,
                        @Param("runId") String runId,
                        @Param("runAttempt") int runAttempt,
                        @Param("claimedAt") Instant claimedAt,
                        @Param("runBudgetSec") Integer runBudgetSec);

    /**
     * Who holds a job (HU-3.1-T2, HU-5.3-T4): its state, claiming run, and
     * dispatched workflow run, never the tarballs or the config.
     * @param jobId the job being inspected
     * @return the three columns, empty when the job does not exist
     */
    @Query(value = "SELECT state AS state, claimed_run_id AS claimedRunId, "
            + "workflow_run_id AS workflowRunId "
            + "FROM grading_job WHERE job_id = :jobId", nativeQuery = true)
    Optional<ClaimRow> findClaim(@Param("jobId") long jobId);

    /**
     * The stored source tarball of a job (HU-3.1-T2). A scalar query, so the
     * other BYTEA column is not loaded. The authorization is in the WHERE: the
     * job must be RUNNING and claimed by {@code runId}, so no bytes are loaded
     * for anyone else.
     * @param jobId the job whose source is read
     * @param runId the calling run
     * @return the bytes, empty when the job does not exist, is not RUNNING, is
     *         claimed by another run, or the column is NULL
     */
    @Query(value = "SELECT source_tarball FROM grading_job "
            + "WHERE job_id = :jobId AND state = " + STATE_RUNNING + " AND claimed_run_id = :runId",
            nativeQuery = true)
    Optional<byte[]> findSourceTarball(@Param("jobId") long jobId, @Param("runId") String runId);

    /**
     * The stored tests tarball of a job (HU-3.1-T2), like {@link #findSourceTarball}.
     * @param jobId the job whose tests are read
     * @param runId the calling run
     * @return the bytes, empty when the job does not exist, is not RUNNING, is
     *         claimed by another run, or the column is NULL
     */
    @Query(value = "SELECT tests_tarball FROM grading_job "
            + "WHERE job_id = :jobId AND state = " + STATE_RUNNING + " AND claimed_run_id = :runId",
            nativeQuery = true)
    Optional<byte[]> findTestsTarball(@Param("jobId") long jobId, @Param("runId") String runId);

    /**
     * The persisted inputs a composition plan is read from (option A): the stored grading.yml JSON and the
     * stored tests tarball, whatever the job state.
     *
     * @param jobId the job
     * @return both columns, either possibly null; empty when the job does not exist
     */
    @Query(value = "SELECT CAST(grading_config AS text) AS gradingConfig, tests_tarball AS testsTarball, "
            + "CAST(component_stacks AS text) AS componentStacks "
            + "FROM grading_job WHERE job_id = :jobId", nativeQuery = true)
    Optional<CompositionInputsRow> findCompositionInputs(@Param("jobId") long jobId);

    /** Projection of the persisted inputs of a composition plan. */
    interface CompositionInputsRow {
        /** @return the stored grading.yml as JSON, null before dispatch */
        String getGradingConfig();

        /** @return the stored tests tarball, null before dispatch */
        byte[] getTestsTarball();

        /** @return the stored component stacks as JSON text, null when the request declared none (V52) */
        String getComponentStacks();
    }

    /** Projection of who holds a job (HU-3.1-T2, HU-5.3-T4). */
    interface ClaimRow {

        /** @return the job state */
        String getState();

        /** @return the run that claimed the job, null before the claim */
        String getClaimedRunId();

        /** @return CI workflow run dispatched for this job, null if none recorded */
        String getWorkflowRunId();
    }

    /** Projection of a job receiving its result (HU-2.3-T4). */
    interface ReceivedJobRow {

        /** @return the job state */
        String getState();

        /** @return the run that claimed the job, null before the claim */
        String getClaimedRunId();

        /** @return the grading.yml stored as JSON, null before the dispatch */
        String getGradingConfig();

        /** @return instant the job was created */
        Instant getCreatedAt();

        /** @return instant the job was claimed */
        Instant getClaimedAt();

        /** @return the CI kind that took the dispatch (Issue #558) */
        String getExecutorKind();

        /** @return automatic retries of an {@code INFRA_ERROR} already spent (issue #555) */
        int getInfraRetryCount();
    }

    /** Projection of a pending job: its ids and what the coordinator fetches. */
    interface PendingJobRow {

        /** @return internal job id */
        long getJobId();

        /** @return public execution being graded */
        UUID getExecutionId();

        /** @return student repository as owner/name */
        String getSourceRepo();

        /** @return student commit sha */
        String getSourceSha();

        /** @return tests repository as owner/name */
        String getTestsRepo();

        /** @return tests commit sha */
        String getTestsSha();

        /** @return path of grading.yml inside the tests tarball */
        String getTestsPath();

        /** @return download attempts already spent */
        int getRetryCount();

        /** @return dispatch attempts already spent */
        int getDispatchRetryCount();

        /** @return switches to the other CI already made */
        int getRedispatchCount();

        /** @return the draft grading.yml of a dry-run, null for a real job */
        String getDraftConfig();

        /** @return when the job was created */
        Instant getCreatedAt();

        /** @return profile the job was accepted with */
        String getProfileId();

        /** @return organization that owns the job */
        UUID getOrganizationId();

        /** @return whether a tool snapshot is stored; its JSON is read where it is used (HU-12.3-T2) */
        boolean getHasToolSnapshot();

        /** @return the stored component stacks as JSON text, null when the request declared none (V52) */
        String getComponentStacks();
    }

    /** Projection of the columns the manifest of a job needs (HU-12.3-T2). */
    interface ManifestRow {

        /** @return internal job id */
        long getJobId();

        /** @return profile the job was accepted with */
        String getProfileId();

        /** @return path of grading.yml inside the tests tarball */
        String getTestsPath();

        /** @return {@code grading_config} as JSON text, null when absent */
        String getGradingConfig();

        /** @return pinned runner image, null when not yet assigned */
        String getRunnerImage();

        /** @return {@code tool_snapshot} as JSON text, null for a legacy row */
        String getToolSnapshot();

        /** @return {@code component_tool_snapshots} as JSON text, null when no component needed freezing */
        String getComponentToolSnapshots();
    }

    /** Projection of a dispatched job for timeout detection (HU-2.4-T1). */
    interface DispatchedJobRow {

        /** @return internal job id */
        long getJobId();

        /** @return public execution being graded */
        UUID getExecutionId();

        /** @return when the coordinator dispatched it */
        Instant getDispatchedAt();

        /** @return the CI that took the dispatch, or {@code null} for legacy rows */
        String getExecutorKind();

        /** @return how many times the job already moved to the other CI (HU-5.6-T8) */
        int getRedispatchCount();
    }

    /** Projection of a running job for timeout detection (HU-2.4-T2). */
    interface RunningJobRow {

        /** @return internal job id */
        long getJobId();

        /** @return public execution being graded */
        UUID getExecutionId();

        /** @return when the run claimed the manifest */
        Instant getClaimedAt();

        /** @return the CI that took the dispatch, or {@code null} for legacy rows */
        String getExecutorKind();

        /** @return how many automatic infrastructure retries the job already spent (V38) */
        int getInfraRetryCount();
    }

    /** Projection of a terminal job still missing its retention deadline (HU-1.2-T6). */
    interface RetentionAnchorRow {

        /** @return internal job id */
        long getJobId();

        /** @return first instant the job became final */
        Instant getAnchorAt();
    }

    /**
     * Counts grading jobs grouped by state for observability metrics (HU-2.3-T6).
     *
     * @return list of state count projections
     */
    @Query("SELECT new ar.edu.utn.frc.tup.p4.grading.adapter.persistence.GradingJobStateCount(e.state, COUNT(e)) "
            + "FROM GradingJobEntity e GROUP BY e.state")
    List<GradingJobStateCount> countJobsByState();

    /**
     * Finds the minimum creation timestamp of jobs in PENDING state (HU-2.3-T6).
     *
     * @return optional instant of the oldest pending job's creation time
     */
    @Query("SELECT MIN(e.createdAt) FROM GradingJobEntity e WHERE e.state = " + STATE_PENDING)
    Optional<Instant> findOldestPendingCreatedAt();

    /**
     * Finds the earliest dispatch instant of jobs still DISPATCHED (issue #564).
     *
     * @return optional instant of the oldest dispatched job's dispatch
     */
    @Query("SELECT MIN(e.dispatchedAt) FROM GradingJobEntity e WHERE e.state = " + STATE_DISPATCHED)
    Optional<Instant> findOldestDispatchedAt();

    /**
     * Finds the execution id for an existing attempt and source sha pair (HU-1.1-T4).
     * Dry-runs and jobs of an {@code evaluation_ref} are excluded, the same predicate as the
     * partial unique index {@code uq_grading_job_source_pair} (HU-9.2-T1, HU-12.2-T2).
     *
     * @param attemptId student attempt id
     * @param sourceSha student commit sha
     * @return optional execution id if a job already exists
     */
    @Query(value = "SELECT execution_id FROM grading_job "
            + "WHERE attempt_id = :attemptId AND source_sha = :sourceSha AND is_dry_run = false "
            + "AND evaluation_ref IS NULL LIMIT 1",
            nativeQuery = true)
    Optional<UUID> findExecutionIdByAttemptIdAndSourceSha(
            @Param("attemptId") String attemptId,
            @Param("sourceSha") String sourceSha);

    /** Finds a real source pair only within its organization.
     * @param attemptId student attempt identifier
     * @param sourceSha student commit identifier
     * @param organizationId organization scope
     * @return execution identifier when the pair already exists
     */
    @Query(value = "SELECT execution_id FROM grading_job "
            + "WHERE organization_id = :organizationId AND attempt_id = :attemptId "
            + "AND source_sha = :sourceSha AND is_dry_run = false AND evaluation_ref IS NULL LIMIT 1",
            nativeQuery = true)
    Optional<UUID> findExecutionIdByAttemptIdAndSourceShaAndOrganizationId(
            @Param("attemptId") String attemptId, @Param("sourceSha") String sourceSha,
            @Param("organizationId") UUID organizationId);

    /**
     * Finds the execution id of the job of an {@code evaluation_ref} on a submission (HU-12.2-T2),
     * the same predicate as the partial unique index {@code uq_grading_job_source_pair_ref}.
     *
     * @param attemptId student attempt id
     * @param sourceSha student commit sha
     * @param evaluationRef opaque reference of the run
     * @return optional execution id if a job already exists
     */
    @Query(value = "SELECT execution_id FROM grading_job WHERE attempt_id = :attemptId "
            + "AND source_sha = :sourceSha AND is_dry_run = false AND evaluation_ref = :evaluationRef LIMIT 1",
            nativeQuery = true)
    Optional<UUID> findExecutionIdByAttemptIdAndSourceShaAndEvaluationRef(
            @Param("attemptId") String attemptId,
            @Param("sourceSha") String sourceSha,
            @Param("evaluationRef") String evaluationRef);

    /** Finds the job of an {@code evaluation_ref} on a submission only within its organization.
     * @param attemptId student attempt identifier
     * @param sourceSha student commit identifier
     * @param evaluationRef opaque reference of the run
     * @param organizationId organization scope
     * @return execution identifier when the job already exists
     */
    @Query(value = "SELECT execution_id FROM grading_job WHERE organization_id = :organizationId "
            + "AND attempt_id = :attemptId AND source_sha = :sourceSha AND is_dry_run = false "
            + "AND evaluation_ref = :evaluationRef LIMIT 1", nativeQuery = true)
    Optional<UUID> findExecutionIdByAttemptIdAndSourceShaAndEvaluationRefAndOrganizationId(
            @Param("attemptId") String attemptId, @Param("sourceSha") String sourceSha,
            @Param("evaluationRef") String evaluationRef, @Param("organizationId") UUID organizationId);

    /**
     * Acquires the transaction-scoped advisory lock that serializes concurrent
     * requests sharing the same {@code (attempt_id, source_sha)} pair
     * (HU-1.1-T4). The pair lookup and the PENDING job insert are a
     * check-then-act against {@code grading_job}: under READ COMMITTED, two
     * requests with the same pair and different {@code Idempotency-Key} both read
     * "no job yet" and both insert, correcting the same attempt twice. This lock —
     * the same mechanism as the queue-depth guard — makes the second request wait
     * until the first commits, so its lookup sees the winner. It is released at
     * commit or rollback. The lock only serializes the check-then-act; the partial
     * unique index {@code uq_grading_job_source_pair} (V17, narrowed to non-dry-run
     * jobs by V24) is the backstop that rejects a duplicate pair if a writer ever
     * skips the lock.
     *
     * @param pairKey stable pair key, {@code attempt_id + ':' + source_sha}
     */
    @Query(value = "SELECT pg_advisory_xact_lock(hashtextextended(:pairKey, 0))", nativeQuery = true)
    void acquireSourcePairLock(@Param("pairKey") String pairKey);

    /**
     * Counts the grading jobs belonging to a profile that are in any of the given states (HU-8.2-T1).
     *
     * @param profileId profile identifier
     * @param states collection of job states
     * @return count of matching jobs
     */
    long countByProfileIdAndStateIn(String profileId, Collection<String> states);

    /**
     * Acquires the advisory lock for a challenge tuple (HU-9.4-T1).
     *
     * @param challengeKey canonical key {@code tests_repo:tests_path}
     */
    @Query(value = "SELECT pg_advisory_xact_lock(hashtextextended(:challengeKey, 0))", nativeQuery = true)
    void acquireChallengeLock(@Param("challengeKey") String challengeKey);

    /** Counts in-flight dry-runs for an organization and challenge.
     * @param organizationId organization scope
     * @param testsRepo private tests repository
     * @param testsPath path within the tests repository
     * @param states in-flight job states
     * @return number of matching dry-runs
     */
    @Query(value = "SELECT count(*) FROM grading_job WHERE organization_id = :organizationId "
            + "AND tests_repo = :testsRepo AND tests_path = :testsPath AND is_dry_run = true "
            + "AND state IN (:states)", nativeQuery = true)
    long countOrganizationInFlightDryRuns(@Param("organizationId") UUID organizationId,
            @Param("testsRepo") String testsRepo, @Param("testsPath") String testsPath,
            @Param("states") Collection<String> states);

    /** Counts recent dry-runs for an organization and challenge.
     * @param organizationId organization scope
     * @param testsRepo private tests repository
     * @param testsPath path within the tests repository
     * @param since start of the sliding window
     * @return number of matching dry-runs
     */
    @Query(value = "SELECT count(*) FROM grading_job WHERE organization_id = :organizationId "
            + "AND tests_repo = :testsRepo AND tests_path = :testsPath "
            + "AND is_dry_run = true AND created_at >= :since", nativeQuery = true)
    long countOrganizationDryRunsInWindow(@Param("organizationId") UUID organizationId,
            @Param("testsRepo") String testsRepo, @Param("testsPath") String testsPath,
            @Param("since") Instant since);

    /** Finds the oldest recent dry-run for an organization and challenge.
     * @param organizationId organization scope
     * @param testsRepo private tests repository
     * @param testsPath path within the tests repository
     * @param since start of the sliding window
     * @return oldest creation time when a matching dry-run exists
     */
    @Query(value = "SELECT MIN(created_at) FROM grading_job WHERE organization_id = :organizationId "
            + "AND tests_repo = :testsRepo AND tests_path = :testsPath "
            + "AND is_dry_run = true AND created_at >= :since", nativeQuery = true)
    Optional<Instant> findOldestOrganizationDryRunCreatedAtInWindow(@Param("organizationId") UUID organizationId,
            @Param("testsRepo") String testsRepo, @Param("testsPath") String testsPath,
            @Param("since") Instant since);

    /** Reads a dry-run only inside the owning organization.
     * @param dryRunId dry-run identifier
     * @param organizationId organization scope
     * @return dry-run view when present
     */
    @Query(value = "SELECT execution_id AS executionId, state, config_sha256 AS configSha256, "
            + "created_at AS createdAt, completed_at AS completedAt, requested_by AS requestedBy, "
            + "result, score_earned AS scoreEarned, score_max AS scoreMax, grading_config AS gradingConfig, "
            + "failure_cause AS failureCause "
            + "FROM grading_job WHERE execution_id = :dryRunId AND organization_id = :organizationId "
            + "AND is_dry_run = true", nativeQuery = true)
    Optional<DryRunRow> findDryRunByIdAndOrganizationId(@Param("dryRunId") UUID dryRunId,
                                                         @Param("organizationId") UUID organizationId);

    /** Projection of a dry-run for its GET (HU-9.2-T6, Fix #415). */
    interface DryRunRow {

        /** @return id of the dry-run */
        UUID getExecutionId();

        /** @return internal state of the job */
        String getState();

        /** @return normalized result JSON, null until acceptance */
        String getResult();

        /** @return points earned, null until graded */
        BigDecimal getScoreEarned();

        /** @return points available, null until graded */
        BigDecimal getScoreMax();

        /** @return hex SHA-256 of the draft */
        String getConfigSha256();

        /** @return instant the dry-run was accepted */
        Instant getCreatedAt();

        /** @return instant it ended, null while in flight */
        Instant getCompletedAt();

        /** @return grading.yml as JSON, written at dispatch */
        String getGradingConfig();

        /** @return teacher who requested the dry-run (Fix #415) */
        String getRequestedBy();

        /** @return recorded failure cause (HU-12.1-T2) */
        String getFailureCause();
    }
}
